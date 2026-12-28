package com.quality.insights;

import com.alibaba.excel.EasyExcel;
import com.quality.common.vo.ReqImportVO;
import com.quality.entity.ReqRequirement;
import com.quality.mapper.ReqRequirementMapper;
import com.quality.service.ReqRequirementService;
import com.quality.service.impl.ReqRequirementServiceImpl;
import com.sun.net.httpserver.HttpServer;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.io.*;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Function;
import static com.quality.insights.InsightsController.*;
import static org.junit.jupiter.api.Assertions.*;

public class QualityMindTest {
    static <T> T fake(Class<T> type, Function<Object[],Object> fn) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(),new Class[]{type},(p,m,args)->fn.apply(args)));
    }
    ModelTools local = new ModelTools("","","");

    @Test void dateAndLanguage() {
        var d = LocalDate.of(2024,3,1);
        assertEquals(d.minusDays(1),window("上月",d).end());
        assertEquals(LocalDate.of(2024,2,19),window("上周",d).start());
        var api = new InsightsController(local,null,null);
        for (var p: PERIODS) for(var g: GROUPS.keySet()) {
            assertEquals(new Plan(p,g), api.parse(new Input(p+"各"+g+"需求量",false,"")));
        }
        assertThrows(IllegalArgumentException.class,()->api.parse(new Input("去年销售额",false,"")));
    }

    @Test void reportAndCases() {
        var a = new ReqRequirement();
        a.setId(7L); a.setTaskName("首页公告置顶"); a.setConclusion(SELF);
        var b = new ReqRequirement();
        b.setId(8L); b.setTaskName(a.getTaskName()); b.setConclusion(JOIN);
        List<ReqRequirement> data = new ArrayList<>(List.of(a));
        var service = fake(ReqRequirementService.class,args -> List.of(Map.of("groupName","南区","total",9,"completed",4,"overdue",2,"testJoin",3)));
        var api = new InsightsController(local,service,fake(ReqRequirementMapper.class,args -> data));
        var report = (Report)api.query(new Input("本周各区域需求量",false,"")).getData();
        assertEquals(2, report.rows().get(0).overdue());
        assertTrue(report.summary().contains("南区"));
        var question = new Input(a.getTaskName(),false,"");
        assertEquals(SELF,((Advice)api.suggest(question).getData()).suggestion());
        data.add(b);
        assertEquals(REVIEW,((Advice)api.suggest(question).getData()).suggestion());
        data.clear();
        assertEquals(REVIEW,((Advice)api.suggest(question).getData()).suggestion());
    }

    @Test void sql() throws Exception {
        var c = new Configuration();
        c.getTypeAliasRegistry().registerAlias(ReqRequirement.class);
        String xml = "mapper/ReqRequirementMapper.xml";
        try (var in = getClass().getClassLoader().getResourceAsStream(xml)) {
            new XMLMapperBuilder(in,c,xml,c.getSqlFragments()).parse();
        }
        String ns = ReqRequirementMapper.class.getName()+".";
        var args = Map.of("region","华南","status","已完成","taskName","公告","startDate","2026-01-01","endDate","2026-01-31","groupField","region");
        for(String id:List.of("selectList","selectAllForExport","selectExportList","statDimension")){
            String sql = c.getMappedStatement(ns+id).getBoundSql(args).getSql().replaceAll("\\s+"," ");
            assertTrue(sql.contains(id.equals("statDimension") ? "WHERE create_time >= ? AND create_time < DATE_ADD(?, INTERVAL 1 DAY) AND region = ?" : "WHERE region = ? AND status = ? AND task_name LIKE"),sql);
        }
        var batch=c.getMappedStatement(ns+"insertBatch").getBoundSql(Map.of("rows",List.of(new ReqRequirement(),new ReqRequirement())));
        assertEquals(30,batch.getParameterMappings().size());
    }

    @Test void workbook() {
        var out = new ByteArrayOutputStream();
        var row = new ReqImportVO();
        row.setTaskName("模拟需求");
        EasyExcel.write(out,ReqImportVO.class).sheet().doWrite(Collections.nCopies(1001,row));
        var file = new MockMultipartFile("file",out.toByteArray());
        var sizes = new ArrayList<Integer>();
        var service = new ReqRequirementServiceImpl();
        ReflectionTestUtils.setField(service,"reqRequirementMapper",fake(ReqRequirementMapper.class,args -> {
            var rows = (List<?>) args[0];
            assertEquals("模拟需求",((ReqRequirement)rows.get(0)).getTaskName());
            sizes.add(rows.size());
            return rows.size();
        }));
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertEquals(1001,service.importExcel(file,"demo"));
            assertEquals(List.of(500,500,1),sizes);
            assertEquals(1,TransactionSynchronizationManager.getSynchronizations().size());
        } finally { TransactionSynchronizationManager.clearSynchronization(); }
    }

    @Test void toolProtocol() throws Exception {
        var http=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        http.createContext("/",exchange -> {
            String payload=new String(exchange.getRequestBody().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            String period=payload.contains("异常")?"未知":"本月";
            String fn=payload.contains("recommendLayer")?"recommendLayer":"queryRequirements";
            String params=cn.hutool.json.JSONUtil.toJsonStr(fn.equals("recommendLayer") ?
                    Map.of("label",SELF,"reason","影响范围有限") : Map.of("period",period,"dimension","区域"));
            var function=Map.of("name",fn,"arguments",params);
            var message=Map.of("tool_calls",List.of(Map.of("function",function)));
            byte[] body=cn.hutool.json.JSONUtil.toJsonStr(Map.of("choices",List.of(Map.of("message",message)))).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        http.start();
        try {
            var tools = new ModelTools("http://127.0.0.1:"+http.getAddress().getPort(),"mock","");
            var row = new ReqRequirement();
            row.setTaskName("公告展示"); row.setConclusion(SELF);
            var api = new InsightsController(tools,null,fake(ReqRequirementMapper.class,a->List.of(row)));
            assertEquals("区域",api.parse(new Input("按区域看本月",true,"")).dimension());
            assertThrows(IllegalStateException.class,()->api.parse(new Input("异常",true,"")));
            assertEquals(SELF,((Advice)api.suggest(new Input("公告展示",true,"")).getData()).suggestion());
        } finally { http.stop(0); }
    }

    public static void main(String[] args) throws Exception {
        var t = new QualityMindTest();
        t.dateAndLanguage(); t.reportAndCases(); t.sql(); t.workbook(); t.toolProtocol();
        System.out.println("PASS: dates, 48 plans, reports, cases, MyBatis, XLSX (500/500/1), HTTP tools");
    }
}
