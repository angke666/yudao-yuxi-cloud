package cn.iocoder.yudao.module.aiplatform.controller.admin;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties.Actor;
import cn.iocoder.yudao.module.aiplatform.creation.YuxiSessions;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.beans.factory.annotation.Qualifier;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/ai-platform/assistants")
@PreAuthorize("@ss.hasPermission('ai-platform:assistant:use')")
public class AssistantController {
    private final WorkshopProperties settings;
    private final YuxiSessions engine;

    private final ObjectMapper json;

    private final ThreadPoolTaskExecutor streams;

    public AssistantController(WorkshopProperties settings, YuxiSessions engine, ObjectMapper json,
            @Qualifier("assistantStreamExecutor") ThreadPoolTaskExecutor streams) {
        this.streams = streams;
        this.json = json;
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

    public record Tool(String id, String name, String status, Map<String, String> result) {}
    public record ReviewCall(String id, String name, Map<String, String> fields, List<String> choices) {}
    public record Approval(String turnId, String waitpointId, List<ReviewCall> calls) {}
    public record History(List<Message> messages, String status, boolean hasEarlier, List<Tool> tools, Approval approval) {}
    public record Decision(String callId, String decision) {}
    public record Review(String turnId, String waitpointId, List<Decision> decisions) {}
    public record Subscription(String cursor) {}

    @GetMapping("/catalog")
    public CommonResult<List<String>> catalog() {
        return success(
                settings.currentActor("assistant").binding().getAssistants().keySet().stream()
                        .sorted()
                        .toList());
    }

    public record CatalogEntry(String code, String name, String description) {}

    @GetMapping("/catalog/entries")
    public CommonResult<List<CatalogEntry>> entries() {
        Actor actor = settings.currentActor("assistant");
        var bySlug = new HashMap<String, JsonNode>();
        for (JsonNode agent : engine.agentDirectory(actor)) bySlug.put(agent.path("id").asText(), agent);
        List<CatalogEntry> result = new ArrayList<>();
        new TreeMap<>(actor.binding().getAssistants()).forEach((code, slug) -> {
            JsonNode visible = bySlug.get(slug);
            if (visible != null) result.add(new CatalogEntry(code, visible.path("name").asText(code),
                    visible.path("description").asText("")));
        });
        return success(result);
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
        Actor actor = settings.currentActor("assistant");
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
        Actor actor = settings.currentActor("assistant");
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
        Actor actor = settings.currentActor("assistant");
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
        Actor actor = settings.currentActor("assistant");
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
        Actor actor = settings.currentActor("assistant");
        JsonNode session = own(actor, code, id);
        return success(history(actor, id, session));
    }

    private History history(Actor actor, UUID id, JsonNode session) {
        JsonNode page =
                engine.request(actor, "GET", "/" + id + "/items?limit=100&order=desc", null, null);
        List<Message> rows = new ArrayList<>();
        List<JsonNode> items = new ArrayList<>();
        page.path("data").forEach(items::add);
        Collections.reverse(items);
        Map<String, Tool> tools = new LinkedHashMap<>();
        for (JsonNode item : items) {
            Tool tool = tool(actor, item, tools);
            if (tool != null) tools.put(tool.id(), tool);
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
        return new History(rows, session.path("status").asText(), page.path("has_more").asBoolean(),
                List.copyOf(tools.values()), approval(actor, session));
    }

    // Only explicitly published scalar fields can be displayed by employee clients.
    private Map<String, String> fields(JsonNode source, Set<String> allowed) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String field : allowed) {
            JsonNode value = source.path(field);
            if (value.isValueNode() && !value.isNull() && value.asText().length() <= 2000)
                fields.put(field, value.asText());
        }
        return fields;
    }

    private Tool tool(Actor actor, JsonNode item, Map<String, Tool> known) {
        String type = item.path("type").asText();
        String id = ("function_call_output".equals(type) ? item.path("yuxi").path("call_item_id") : item.path("id")).asText();
        if (id.isEmpty()) return null;
        Tool previous = known.get(id);
        if ("function_call".equals(type))
            return new Tool(id, item.path("name").asText(), item.path("status").asText(),
                    previous == null ? Map.of() : previous.result());
        if (!"function_call_output".equals(type)) return null;
        String name = previous == null ? "" : previous.name();
        String status = item.path("status").asText();
        var published = actor.binding().getToolResultFields().getOrDefault(name, Set.of());
        Map<String, String> result = "completed".equals(status) && !item.hasNonNull("error")
                ? toolResultFields(item.path("output"), published) : Map.of();
        return new Tool(id, name, status, result);
    }

    private Map<String, String> toolResultFields(JsonNode output, Set<String> published) {
        if (published.isEmpty()) return Map.of();
        if (output.isArray()) {
            if (output.size() != 1 || !"input_text".equals(output.get(0).path("type").asText())) return Map.of();
            output = output.get(0).path("text");
            if (!output.isTextual()) return Map.of();
        }
        if (output.isTextual()) {
            if (output.textValue().length() > 65536) return Map.of();
            try {
                output = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readTree(output.textValue());
            } catch (IOException ignored) {
                return Map.of();
            }
        }
        return output != null && output.isObject() ? fields(output, published) : Map.of();
    }

    private Approval approval(Actor actor, JsonNode session) {
        JsonNode turn = session.path("yuxi").path("current_turn");
        JsonNode point = turn.path("waitpoint");
        if (!"requires_action".equals(session.path("status").asText()) ||
                !"approval".equals(point.path("kind").asText())) return null;
        List<ReviewCall> calls = new ArrayList<>();
        for (JsonNode call : point.path("calls")) {
            String name = call.path("name").asText();
            JsonNode args = call.path("args");
            var values = fields(args, actor.binding().getToolReviewFields().getOrDefault(name, Set.of()));
            List<String> choices = new ArrayList<>();
            for (JsonNode option : call.path("allowed_decisions")) {
                String choice = option.asText();
                if ("reject".equals(choice) || ("approve".equals(choice) && args.isObject() && values.size() == args.size()))
                    choices.add(choice);
            }
            calls.add(new ReviewCall(call.path("call_id").asText(), name, values, choices));
        }
        return new Approval(turn.path("id").asText(), point.path("id").asText(), calls);
    }

    @PostMapping("/{code}/sessions/{id}/approval")
    public CommonResult<Boolean> decide(@PathVariable String code, @PathVariable UUID id,
            @RequestHeader("Idempotency-Key") UUID key, @RequestBody Review review) {
        Actor actor = settings.currentActor("assistant");
        JsonNode session = own(actor, code, id);
        if (review.decisions() == null || review.decisions().isEmpty() || review.decisions().size() > 100)
            throw new ServiceException(400, "请选择每个工具的处理方式");
        Approval pending = approval(actor, session);
        List<Map<String,String>> decisions = new ArrayList<>();
        for (Decision decision : review.decisions()) {
            if (decision == null || decision.callId() == null ||
                    !("approve".equals(decision.decision()) || "reject".equals(decision.decision())))
                throw new ServiceException(400, "无效的审批决定");
            decisions.add(Map.of("call_id", decision.callId(), "decision", decision.decision()));
        }
        if (review.turnId() == null || review.waitpointId() == null) throw new ServiceException(400, "缺少等待点");
        if (pending != null && pending.waitpointId().equals(review.waitpointId())) {
            if (!pending.turnId().equals(review.turnId()) || pending.calls().size() != decisions.size())
                throw new ServiceException(409, "待确认操作已变化");
            for (int i = 0; i < pending.calls().size(); i++) {
                ReviewCall call = pending.calls().get(i);
                Decision decision = review.decisions().get(i);
                if (!call.id().equals(decision.callId()) || !call.choices().contains(decision.decision()))
                    throw new ServiceException(403, "该操作未开放此决定");
            }
        } else {
            // Do not forward a guessed future point which this caller has never reviewed.
            throw new ServiceException(409, "待确认操作已变化，请刷新会话");
        }
        var event = Map.of("type", "yuxi.session.input.resume", "turn_id", review.turnId(),
                "waitpoint_id", review.waitpointId(), "response", Map.of("type", "approval", "decisions", decisions));
        engine.request(actor, "POST", "/" + id + "/events", Map.of("events", List.of(event)), "chat-review-" + key);
        return success(true);
    }

    // POST allows the same read-only subscription through Yudao's authenticated uni-app SSE transport.
    @PostMapping("/{code}/sessions/{id}/events")
    public void events(@PathVariable String code, @PathVariable UUID id, @RequestBody Subscription request,
            HttpServletRequest servletRequest, HttpServletResponse response) throws IOException {
        Actor actor = settings.currentActor("assistant");
        JsonNode session = own(actor, code, id);
        String cursor = request.cursor();
        if (cursor != null && (cursor.length() > 150 || !cursor.matches("[0-9.\\-]+")))
            throw new ServiceException(400, "事件游标无效");
        var async = servletRequest.startAsync();
        async.setTimeout(100000L);
        try {
            streams.execute(() -> {
                try {
                    stream(actor, code, id, session, cursor, response);
                } catch (ServiceException failure) {
                    streamError(response, failure.getCode(), failure.getMessage());
                } catch (IOException failure) {
                    if (!response.isCommitted()) streamError(response, 502, "事件连接暂不可用");
                } finally {
                    async.complete();
                }
            });
        } catch (TaskRejectedException busy) {
            streamError(response, 503, "会话订阅繁忙，请稍后重试");
            async.complete();
        }
    }

    private void streamError(HttpServletResponse response, int code, String message) {
        if (response.isCommitted()) return;
        response.setContentType("application/json;charset=UTF-8");
        try {
            json.writeValue(response.getWriter(), CommonResult.error(code, message));
        } catch (IOException clientLeft) {
            // The client may already have closed its subscription.
        }
    }

    private void stream(Actor actor, String code, UUID id, JsonNode session, String cursor, HttpServletResponse response)
            throws IOException {
        History initial = history(actor, id, session);
        Map<String,Tool> known = new LinkedHashMap<>();
        initial.tools().forEach(tool -> known.put(tool.id(), tool));
        JsonNode current = session.path("yuxi").path("current_turn");
        String baseline = current.path("current_run_id").asText("");
        boolean[] reached = { cursor != null || baseline.isEmpty() };
        boolean settled = Set.of("completed", "failed", "cancelled", "requires_action").contains(initial.status());
        boolean initialConnection = cursor == null;
        String start = initialConnection ? current.path("replay_cursor").asText(null) : cursor;
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
        engine.events(actor, "/" + id + "/events", start, () -> {
            response.setContentType("text/event-stream;charset=UTF-8");
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Accel-Buffering", "no");
            if (initialConnection) frame(response, "", "snapshot", initial);
            else frame(response, "", "ready", Map.of());
        }, (position, event) -> {
            String type = event.path("type").asText();
            String run = event.path("yuxi").path("run_id").asText("");
            if (baseline.equals(run)) reached[0] = true;
            if ("yuxi.session.heartbeat".equals(type)) {
                frame(response, position, "heartbeat", Map.of());
            } else if (reached[0]) {
                boolean replaySettled = initialConnection && settled && baseline.equals(run) && !run.isEmpty();
                switch (type) {
                    case "agent.session.turn.output_text.delta" -> {
                        if (!replaySettled) frame(response, position, "delta",
                                Map.of("id", event.path("item_id").asText(), "text", event.path("delta").asText(), "run", run));
                    }
                    case "agent.session.turn.item.added", "agent.session.turn.item.done" -> {
                        Tool tool = tool(actor, event.path("item"), known);
                        if (tool != null && !replaySettled) {
                            known.put(tool.id(), tool);
                            frame(response, position, "tool", tool);
                        }
                    }
                    case "agent.session.turn.in_progress", "agent.session.turn.completed", "agent.session.turn.failed",
                            "agent.session.turn.cancelled", "yuxi.session.turn.waiting", "yuxi.session.resync" -> {
                        History snapshot = history(actor, id, own(actor, code, id));
                        snapshot.tools().forEach(tool -> known.put(tool.id(), tool));
                        if ("yuxi.session.resync".equals(type))
                            frame(response, "", "gap", Map.of("run", run));
                        frame(response, position, "snapshot", snapshot);
                    }
                }
            }
            if (!reached[0] || System.nanoTime() < deadline) return true;
            frame(response, position, "renew", Map.of());
            return false;
        });
    }

    private void frame(HttpServletResponse response, String cursor, String name, Object data) throws IOException {
        var writer = response.getWriter();
        if (!cursor.isEmpty()) writer.write("id: " + cursor + "\n");
        writer.write("event: " + name + "\ndata: " + json.writeValueAsString(data) + "\n\n");
        writer.flush();
        if (writer.checkError()) throw new java.io.EOFException("Client disconnected");
    }
}
