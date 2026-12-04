package cn.iocoder.yudao.module.aiplatform.review;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import cn.iocoder.yudao.module.aiplatform.workflow.ReviewSettings.Credential;
import cn.iocoder.yudao.module.aiplatform.workflow.WorkflowStore.Release;
import cn.iocoder.yudao.module.aiplatform.workflow.WorkflowStore.Run;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

@Component
public class ReviewEngine {
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json;
    private final String base;

    public ReviewEngine(ObjectMapper json, WorkshopProperties config) {
        this.json = json;
        base = config.getBaseUrl().toString().replaceAll("/+$", "") + "/api/v1/";
    }

    private JsonNode call(String path, String key, Object post, String intent) {
        try {
            var req =
                    HttpRequest.newBuilder(URI.create(base + path))
                            .timeout(Duration.ofSeconds(20))
                            .header("Authorization", "Bearer " + key);
            if (post != null)
                req.header("Idempotency-Key", intent)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(post)));
            var res = http.send(req.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var body = res.body()) {
                if (res.statusCode() == 404 || res.statusCode() == 403 || res.statusCode() == 401)
                    throw new ServiceException(403, "助手或制度访问已撤销");
                if (res.statusCode() / 100 != 2) throw new ServiceException(502, "引擎请求未获确认，可恢复运行");
                return json.readTree(body);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ServiceException(503, "服务正在重启");
        } catch (IOException e) {
            throw new ServiceException(503, "引擎暂不可用");
        }
    }

    public void authorize(Credential user, Release release) {
        call("agents/" + release.agent(), user.key(), null, null);
        for (var kb : call("knowledge/tools/list_kbs", user.knowledgeKey(), null, null))
            if (release.knowledge().equals(kb.path("kb_id").asText())) return;
        throw new ServiceException(403, "制度库授权已撤销");
    }

    public String start(Credential user, Run run) {
        String input = "请审核合同 " + run.subject() + "。请查询登记簿当前状态和流转号，检索本机构超过额度的复核制度并给出来源。";
        return UUID.fromString(
                        call(
                                        "agents/sessions",
                                        user.key(),
                                        Map.of(
                                                "agent_id",
                                                run.release().agent(),
                                                "input",
                                                input,
                                                "title",
                                                "合同审核 " + run.subject()),
                                        "review-" + run.id())
                                .path("id")
                                .asText())
                .toString();
    }

    public record Result(String evidence, boolean valid) {}

    public Result poll(Credential user, Run run) {
        String prefix = "agents/sessions/" + run.session() + "/turns";
        var turns = call(prefix + "?limit=1&order=asc", user.key(), null, null).path("data");
        if (turns.isEmpty()) return null;
        var turn = turns.get(0);
        String state = turn.path("status").asText();
        if (Set.of("failed", "cancelled", "requires_action").contains(state))
            return new Result("助手未完成查询", false);
        if (!state.equals("completed")) return null;
        var items =
                call(
                                prefix
                                        + "/"
                                        + UUID.fromString(turn.path("id").asText())
                                        + "/items?limit=100",
                                user.key(),
                                null,
                                null)
                        .path("data");
        Map<String, String> names = new HashMap<>();
        for (var item : items)
            if (item.path("type").asText().equals("function_call"))
                names.put(item.path("call_id").asText(), item.path("name").asText());
        var evidence = json.createObjectNode();
        for (var item : items) {
            if (!item.path("type").asText().equals("function_call_output")
                    || item.path("error").asBoolean()) continue;
            var name = names.get(item.path("call_id").asText());
            for (var part : item.path("output")) {
                JsonNode payload;
                try {
                    payload = json.readTree(part.path("text").asText());
                } catch (IOException e) {
                    continue;
                }
                if (payload == null) continue;
                if ("lookup_contract".equals(name)
                        && run.subject().equals(payload.path("合同编号").asText())
                        && !payload.path("当前状态").asText().isBlank()
                        && !payload.path("流转号").asText().isBlank())
                    evidence.set("contract", payload);
                if ("query_kb".equals(name))
                    for (var hit : payload.path("results"))
                        if (run.release().knowledge().equals(hit.path("kb_id").asText())
                                && run.release().source().equals(hit.path("file_id").asText())
                                && !hit.path("content").asText().isBlank()) {
                            evidence.put("policy", hit.path("content").asText());
                            evidence.put("source", run.release().source());
                        }
            }
        }
        boolean valid = evidence.has("contract") && evidence.has("policy");
        return new Result(valid ? evidence.toString() : "本轮未取得两项有效证据，请新建审核", valid);
    }
}
