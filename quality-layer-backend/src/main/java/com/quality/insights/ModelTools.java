package com.quality.insights;

import cn.hutool.json.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** OpenAI-compatible Chat Completions. Only explicitly configured deployments send requests. */
@Component
public class ModelTools {
    private final String url, model, key;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    public ModelTools(@Value("${QM_URL:}") String url, @Value("${QM_MODEL:}") String model,
                      @Value("${QM_KEY:}") String key) {
        this.url = url;
        this.model = model;
        this.key = key;
    }

    public boolean enabled() { return !url.isBlank() && !model.isBlank(); }

    JSONObject call(String tool, String instruction, String input, Map<String,List<String>> choices) {
        if (!enabled()) throw new IllegalStateException("未配置模型，请使用示例问题");
        Map<String,Object> fields = new LinkedHashMap<>();
        choices.forEach((k,v) -> fields.put(k, Map.of("type","string","enum",v)));
        var schema = Map.of("type","object","properties",fields,"required",fields.keySet(),"additionalProperties",false);
        var fn = Map.of("name",tool,"description",instruction,"parameters",schema);
        var body = Map.of("model",model, "messages",List.of(
                Map.of("role","system","content",instruction), Map.of("role","user","content",input)),
                "tools",List.of(Map.of("type","function","function",fn)),
                "tool_choice",Map.of("type","function","function",Map.of("name",tool)));
        try {
            var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                    .header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSONUtil.toJsonStr(body)));
            if (!key.isBlank()) request.header("Authorization","Bearer " + key);
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
            if (response.statusCode() != 200) throw new IllegalStateException();
            var calls = JSONUtil.parseObj(response.body()).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getJSONArray("tool_calls");
            var function = calls.getJSONObject(0).getJSONObject("function");
            if (calls.size()!=1 || !tool.equals(function.getStr("name"))) throw new IllegalStateException();
            var args = JSONUtil.parseObj(function.getStr("arguments"));
            if (!args.keySet().equals(choices.keySet())) throw new IllegalStateException();
            choices.forEach((k,v) -> {
                if (!(args.get(k) instanceof String value) || !v.contains(value)) throw new IllegalStateException();
            });
            return args;
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("模型调用失败或返回了无效参数，请检查配置或使用本地模式");
        }
    }
}
