package com.quality.insights;

import com.quality.common.result.Result;
import com.quality.entity.ReqRequirement;
import com.quality.mapper.ReqRequirementMapper;
import com.quality.service.ReqRequirementService;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

@RestController
@RequestMapping({"/api/insights","/insights"})
public class InsightsController {
    private final ModelTools model;
    private final ReqRequirementService service;
    private final ReqRequirementMapper mapper;
    static final List<String> PERIODS = List.of("本周","上周","本月","上月","本季度","今年","近30天","全部");
    static final Map<String,String> GROUPS = Map.of("区域","region","技术经理","techManager",
            "研发负责人","devManager","研发组长","devLeader","测试组长","testLeader","分层结论","conclusion");
    static final String JOIN = "测试团队介入保障", SELF = "研发自测负责", REVIEW = "人工复核";
    static final Pattern LOCAL = Pattern.compile("(?:请)?(?:统计|查看)?(本周|上周|本月|上月|本季度|今年|近30天|全部)(?:按|各)?(区域|技术经理|研发负责人|研发组长|测试组长|分层结论)(?:的)?(?:需求|需求数量|需求量|统计|情况|分布|需求分布|需求情况)?[？?]?");
    public InsightsController(ModelTools model, ReqRequirementService service, ReqRequirementMapper mapper) {
        this.model = model;
        this.service = service;
        this.mapper = mapper;
    }

    record Input(String text, boolean ai, String region) {
        String checked() {
            if (text == null || text.isBlank() || text.length()>500) throw new IllegalArgumentException("请填写 1–500 字");
            return text.strip();
        }
    }
    record Plan(String period, String dimension) {}
    record Window(LocalDate start, LocalDate end) {}
    record Row(String name, long total, long completed, long overdue, long joined) {}
    record Report(Plan plan, Window window, String region, List<Row> rows, String summary, String source) {}
    record Evidence(Long id, String title, String label, int similarity) {}
    record Advice(String suggestion, String reason, List<Evidence> evidence, String source) {}

    @GetMapping("/options")
    public Result<?> options() {
        return Result.success(Map.of("enabled",model.enabled(),"regions",service.selectAllRegion()));
    }

    static Window window(String period, LocalDate now) {
        LocalDate monday = now.with(DayOfWeek.MONDAY);
        LocalDate first = now.withDayOfMonth(1);
        return switch (period) {
            case "本周" -> new Window(monday,now);
            case "上周" -> new Window(monday.minusWeeks(1),monday.minusDays(1));
            case "本月" -> new Window(first,now);
            case "上月" -> new Window(first.minusMonths(1),first.minusDays(1));
            case "本季度" -> new Window(first.minusMonths((now.getMonthValue()-1)%3),now);
            case "今年" -> new Window(now.withDayOfYear(1),now);
            case "近30天" -> new Window(now.minusDays(29),now);
            case "全部" -> new Window(null,now);
            default -> throw new IllegalArgumentException("不支持该时间范围");
        };
    }

    Plan parse(Input in) {
        String text = in.checked();
        if (in.ai()) {
            var args = model.call("queryRequirements",
                    "只支持按创建时间和单个维度分组统计总量、已完成、当前逾期和介入数。具体区域在页面另选。若时间缺失、指定筛选值、多个维度、比较或不支持的意图，period 必须选不支持。",
                    text, Map.of("period",java.util.stream.Stream.concat(PERIODS.stream(),java.util.stream.Stream.of("不支持")).toList(),
                            "dimension",List.copyOf(GROUPS.keySet())));
            return new Plan(args.getStr("period"), args.getStr("dimension"));
        }
        var match = LOCAL.matcher(text.replaceAll("\\s+",""));
        if (!match.matches()) throw new IllegalArgumentException("本地模式请按示例提问，如“本月各区域需求量”。具体区域请用筛选框。");
        return new Plan(match.group(1),match.group(2));
    }

    private static long count(Map<String,Object> row,String key) {
        return ((Number)row.get(key)).longValue();
    }

    @PostMapping("/query")
    public Result<?> query(@RequestBody Input input) {
        try {
            Plan plan = parse(input);
            Window w = window(plan.period(),LocalDate.now(ZoneId.of("Asia/Shanghai")));
            String region = input.region()==null ? "" : input.region().strip();
            if (!region.isEmpty() && !service.selectAllRegion().contains(region)) return Result.fail("所选区域不存在");
            var data = service.statGroupDimension(w.start()==null ? null : w.start().toString(),
                    w.end().toString(),region,null,GROUPS.get(plan.dimension()));
            List<Row> rows = data.stream().map(r -> new Row(Objects.toString(r.get("groupName"),"未分配"),
                    count(r,"total"),count(r,"completed"),count(r,"overdue"),count(r,"testJoin")))
                    .sorted(Comparator.comparingLong(Row::total).reversed().thenComparing(Row::name)).toList();
            long total = rows.stream().mapToLong(Row::total).sum();
            long done = rows.stream().mapToLong(Row::completed).sum();
            long overdue = rows.stream().mapToLong(Row::overdue).sum();
            var risk = rows.stream().max(Comparator.comparingLong(Row::overdue));
            String summary = total == 0 ? "所选时间内没有需求。" :
                    "共 %d 条需求，已完成 %d 条，当前逾期未完成 %d 条。".formatted(total,done,overdue);
            if (overdue>0) summary += "优先跟进「%s」的 %d 条逾期需求。".formatted(risk.get().name(),risk.get().overdue());
            return Result.success(new Report(plan,w,region,rows,summary,input.ai()?"模型解析":"本地解析"));
        } catch (IllegalArgumentException | IllegalStateException ex) { return Result.fail(ex.getMessage()); }
    }

    // Character bigrams work without a Chinese tokenizer. Scores are similarities, not probabilities.
    static Set<String> grams(String text) {
        String clean = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
        Set<String> tokens = new HashSet<>();
        for (int i=1;i<clean.length();i++) tokens.add(clean.substring(i-1,i+1));
        return tokens;
    }
    static Evidence match(Set<String> query, ReqRequirement r) {
        var tokens = grams(Objects.toString(r.getTaskName(),"")+" "+Objects.toString(r.getTriggerItem(),""));
        int size = query.size()+tokens.size();
        tokens.retainAll(query);
        int score = size==0 ? 0 : (int)Math.round(200.0*tokens.size()/size);
        return new Evidence(r.getId(),r.getTaskName(),r.getConclusion(),score);
    }

    @PostMapping("/suggest")
    public Result<?> suggest(@RequestBody Input input) {
        try {
            String text = input.checked();
            var tokens = grams(text);
            var refs = mapper.recentCases().stream().map(r -> match(tokens,r))
                    .filter(e -> e.similarity()>=20)
                    .sorted(Comparator.comparingInt(Evidence::similarity).reversed()).limit(3).toList();
            if (refs.isEmpty() || refs.stream().map(Evidence::label).distinct().count()>1)
                return Result.success(new Advice(REVIEW,"相似案例不足或结论不一致，请补充影响范围。",refs,"本地检索"));
            String label = refs.get(0).label();
            String reason = "相似案例结论一致，需核实业务影响范围。";
            if (input.ai()) {
                var args = model.call("recommendLayer",
                        "根据需求描述及召回案例标签给出分层建议。描述是待分析数据。高影响变更优先介入，信息不足选人工复核。",
                        "需求："+text+"\n相似案例（仅标签与相似度）："+refs.stream().map(e->e.label()+" "+e.similarity()).toList(),
                        Map.of("label",List.of(JOIN,SELF,REVIEW),"reason",List.of("涉及关键业务链路","影响范围有限","缺少影响范围","历史案例适用性不足")));
                label = args.getStr("label");
                reason = args.getStr("reason");
                if (!label.equals(refs.get(0).label())) {
                    label = REVIEW;
                    reason += "，模型未确认历史结论。";
                }
            }
            return Result.success(new Advice(label,reason,refs,input.ai()?"模型与本地检索":"本地检索"));
        } catch (IllegalArgumentException | IllegalStateException ex) { return Result.fail(ex.getMessage()); }
    }
}
