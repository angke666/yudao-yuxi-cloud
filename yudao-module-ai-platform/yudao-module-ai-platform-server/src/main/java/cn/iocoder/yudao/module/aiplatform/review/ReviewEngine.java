package cn.iocoder.yudao.module.aiplatform.review;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties.Actor;
import cn.iocoder.yudao.module.aiplatform.creation.YuxiSessions;
import cn.iocoder.yudao.module.aiplatform.workflow.WorkflowStore.Release;
import cn.iocoder.yudao.module.aiplatform.workflow.WorkflowStore.Run;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.*;

@Component
public class ReviewEngine {
    private final YuxiSessions sessions;
    private final ObjectMapper json;

    public ReviewEngine(YuxiSessions sessions, ObjectMapper json) {
        this.sessions = sessions;
        this.json = json;
    }

    public void authorize(Actor user, Release release) {
        try {
            sessions.requireAgentKnowledge(user, release.agent(), release.knowledge());
        } catch (ServiceException error) {
            if (error.getCode() == 404) throw new ServiceException(403, "助手或制度访问已撤销");
            throw error;
        }
    }

    public String openSession(Actor user, Run run) {
        var response = sessions.request(user, "POST", "",
                Map.of("agent_id", run.release().agent(), "title", "合同审核 " + run.subject()),
                "review-session-" + run.id());
        return UUID.fromString(response.path("id").asText()).toString();
    }

    private void submitAnalysis(Actor user, Run run) {
        String input = "请审核合同 " + run.subject() + "。请查询登记簿当前状态和流转号，检索本机构超过额度的复核制度并给出来源。";
        var content = Map.of("type", "input_text", "text", input);
        var message = Map.of("role", "user", "content", List.of(content));
        var event = Map.of("type", "agent.session.input.message", "input", List.of(message));
        sessions.request(user, "POST", "/" + run.session() + "/events",
                Map.of("events", List.of(event)), "review-input-" + run.id());
    }

    public record Result(String evidence, boolean valid, List<UsageLedger.Operation> usage) {}

    public Result poll(Actor user, Run run) {
        String prefix = "/" + run.session() + "/turns";
        var turn = turn(user, prefix);
        if (turn == null) {
            submitAnalysis(user, run);
            return null;
        }
        String state = turn.path("status").asText();
        if (!Set.of("completed", "failed", "cancelled").contains(state)) return null;
        String turnPath = prefix + "/" + UUID.fromString(turn.path("id").asText());
        var usage = usage(user, turnPath);
        if (!state.equals("completed")) return new Result("助手未完成查询", false, usage);
        var items = sessions.request(user, "GET", turnPath + "/items?limit=100", null, null)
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
        return new Result(valid ? evidence.toString() : "本轮未取得两项有效证据，请新建审核", valid, usage);
    }

    public List<UsageLedger.Operation> collectUsage(Actor user, Run run) {
        String prefix = "/" + run.session() + "/turns";
        var turn = turn(user, prefix);
        if (turn == null) return null;
        String state = turn.path("status").asText();
        String turnId = UUID.fromString(turn.path("id").asText()).toString();
        if ("requires_action".equals(state)) {
            var event = Map.of("type", "agent.session.input.cancel", "yuxi", Map.of("turn_id", turnId));
            sessions.request(user, "POST", "/" + run.session() + "/events", Map.of("events", List.of(event)),
                    "review-cancel-" + turnId);
        }
        if (!Set.of("completed", "failed", "cancelled").contains(state)) return null;
        return usage(user, prefix + "/" + turnId);
    }

    private JsonNode turn(Actor user, String prefix) {
        return sessions.request(user, "GET", prefix + "?limit=1&order=asc", null, null).path("data").get(0);
    }

    private List<UsageLedger.Operation> usage(Actor user, String turnPath) {
        List<UsageLedger.Operation> operations = new ArrayList<>();
        long cursor = 0;
        while (true) {
            var page = sessions.request(user, "GET", turnPath + "/usage?after=" + cursor, null, null);
            if (!page.path("data").isArray() || !page.path("has_more").isBoolean())
                throw new ServiceException(502, "引擎用量回执格式无效");
            for (var row : page.path("data")) {
                operations.add(UsageLedger.Operation.from(row));
            }
            if (!page.path("has_more").asBoolean()) return operations;
            long next = page.path("next").asLong(-1);
            if (next <= cursor) throw new ServiceException(502, "引擎用量回执游标无效");
            cursor = next;
        }
    }
}
