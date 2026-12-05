package cn.iocoder.yudao.module.aiplatform.controller.admin;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties.Actor;
import cn.iocoder.yudao.module.aiplatform.creation.YuxiSessions;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/ai-platform/assistants")
@PreAuthorize("@ss.hasPermission('ai-platform:assistant:use')")
public class AssistantController {
    private final WorkshopProperties settings;
    private final YuxiSessions engine;

    public AssistantController(WorkshopProperties settings, YuxiSessions engine) {
        this.settings = settings;
        this.engine = engine;
    }

    public record Question(String text, String model) {
        String value() {
            if (text == null || text.isBlank() || text.length() > 8000)
                throw new ServiceException(400, "请输入 1 至 8000 个字符");
            return text.strip();
        }
    }

    public record Session(String id, String title, String status) {}

    public record Message(String id, String role, String text) {}

    public record History(List<Message> messages, String status, boolean hasEarlier) {}

    @GetMapping("/catalog")
    public CommonResult<List<String>> catalog() {
        return success(
                settings.currentActor().binding().getAssistants().keySet().stream()
                        .sorted()
                        .toList());
    }

    private String allowed(Actor actor, String code) {
        String slug = actor.binding().getAssistants().get(code);
        if (slug == null) throw new ServiceException(403, "本租户未开通此助手");
        engine.requireAgent(actor, slug);
        return slug;
    }

    private Map<String, String> modelOptions(Actor actor, String code) {
        return actor.binding().getAssistantModels().getOrDefault(code, Map.of());
    }

    @GetMapping("/{code}/models")
    public CommonResult<List<String>> models(@PathVariable String code) {
        Actor actor = settings.currentActor();
        allowed(actor, code);
        return success(modelOptions(actor, code).keySet().stream().sorted().toList());
    }

    private String requestedModel(Actor actor, String code, Question question) {
        if (question.model() == null || question.model().isEmpty()) return null;
        String spec = modelOptions(actor, code).get(question.model());
        if (spec == null) throw new ServiceException(403, "此助手未开通该模型");
        return spec;
    }

    private JsonNode own(Actor actor, String code, UUID id) {
        String slug = allowed(actor, code);
        JsonNode session = engine.request(actor, "GET", "/" + id, null, null);
        if (!slug.equals(session.path("agent").path("id").asText())
                || session.path("yuxi").path("archived").asBoolean())
            throw new ServiceException(404, "会话不存在");
        return session;
    }

    private Session summary(JsonNode session) {
        return new Session(
                session.path("id").asText(),
                session.path("yuxi").path("title").asText(),
                session.path("status").asText());
    }

    @GetMapping("/{code}/sessions")
    public CommonResult<List<Session>> list(@PathVariable String code) {
        Actor actor = settings.currentActor();
        String slug = allowed(actor, code);
        List<Session> rows = new ArrayList<>();
        for (JsonNode s :
                engine.request(actor, "GET", "?limit=30&order=desc&agent_id=" + slug, null, null)
                        .path("data"))
            if (slug.equals(s.path("agent").path("id").asText())
                    && !s.path("yuxi").path("archived").asBoolean()) rows.add(summary(s));
        return success(rows);
    }

    @PostMapping("/{code}/sessions")
    public CommonResult<Session> create(
            @PathVariable String code,
            @RequestHeader("Idempotency-Key") UUID key,
            @RequestBody Question body) {
        Actor actor = settings.currentActor();
        String slug = allowed(actor, code);
        String text = body.value();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("agent_id", slug);
        payload.put("input", text);
        payload.put("title", text.substring(0, Math.min(60, text.length())));
        String model = requestedModel(actor, code, body);
        if (model != null) payload.put("agent", Map.of("model", model));
        return success(summary(engine.request(actor, "POST", "", payload, "chat-" + key)));
    }

    @PostMapping("/{code}/sessions/{id}/messages")
    public CommonResult<Boolean> send(
            @PathVariable String code,
            @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") UUID key,
            @RequestBody Question body) {
        Actor actor = settings.currentActor();
        own(actor, code, id);
        var input =
                List.of(
                        Map.of(
                                "role",
                                "user",
                                "content",
                                List.of(Map.of("type", "input_text", "text", body.value()))));
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "agent.session.input.message");
        event.put("input", input);
        String model = requestedModel(actor, code, body);
        if (model != null) event.put("yuxi", Map.of("mode", "follow_up", "model", model));
        engine.request(actor, "POST", "/" + id + "/events", Map.of("events", List.of(event)), "chat-message-" + key);
        return success(true);
    }

    @GetMapping("/{code}/sessions/{id}")
    public CommonResult<History> history(@PathVariable String code, @PathVariable UUID id) {
        Actor actor = settings.currentActor();
        JsonNode session = own(actor, code, id);
        JsonNode page =
                engine.request(actor, "GET", "/" + id + "/items?limit=100&order=desc", null, null);
        List<Message> rows = new ArrayList<>();
        for (JsonNode item : page.path("data")) {
            String role = item.path("role").asText();
            if (!item.path("type").asText().equals("message")
                    || !Set.of("user", "assistant").contains(role)) continue;
            var text = new StringBuilder();
            for (JsonNode part : item.path("content"))
                if ((role.equals("user") ? "input_text" : "output_text")
                        .equals(part.path("type").asText()))
                    text.append(part.path("text").asText(""));
            if (!text.isEmpty()) rows.add(new Message(item.path("id").asText(), role, text.toString()));
        }
        Collections.reverse(rows);
        return success(
                new History(
                        rows, session.path("status").asText(), page.path("has_more").asBoolean()));
    }
}
