package cn.iocoder.yudao.module.aiplatform.creation;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.api.creation.Creation;
import cn.iocoder.yudao.module.aiplatform.api.creation.Creation.Kind;
import cn.iocoder.yudao.module.aiplatform.api.creation.Creation.Work;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties.Actor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class CreationService {
    private static final Set<String> FINISHED = Set.of("completed", "failed", "cancelled", "requires_action");
    private final YuxiSessions upstream;
    private final ObjectMapper json;

    public CreationService(YuxiSessions upstream, ObjectMapper json) {
        this.upstream = upstream;
        this.json = json;
    }

    public Work create(Actor actor, UUID intent, Creation.Request request) {
        if (request.kind() == null) throw new ServiceException(400, "请选择创作类型");
        String title = clean(request.title(), 150, "标题");
        String source = clean(request.source(), 16000, "原文");
        String instructions = clean(request.instructions(), 4000, "要求");
        String language = clean(request.language(), 64, "语言");
        String style = clean(request.style(), 128, "体裁");
        if (title.isBlank()) throw new ServiceException(400, "请填写作品标题或主题");
        if (request.kind() == Kind.translation && (source.isBlank() || language.isBlank()))
            throw new ServiceException(400, "翻译需要原文和目标语言");
        String agent = actor.agent(request.kind());
        upstream.requireAgent(actor, agent);
        // A canonical form is the user's input. Behavior and the model live in the saved Yuxi Agent.
        String input = json.createObjectNode().put("title", title).put("source", source)
                .put("instructions", instructions).put("language", language).put("style", style).toString();
        if (input.length() > 32768) throw new ServiceException(400, "输入超过创作助手上限");
        JsonNode session = upstream.request(actor, "POST", "", Map.of("agent_id", agent, "input", input, "title", title),
                "creation-" + intent);
        return summary(actor, session);
    }

    private static String clean(String value, int max, String label) {
        String text = value == null ? "" : value.strip();
        if (text.length() > max) throw new ServiceException(400, label + "过长");
        return text;
    }

    public Creation.Page list(Actor actor, Kind kind, UUID after, int limit) {
        if (limit < 1 || limit > 50) throw new ServiceException(400, "分页数量必须在 1–50 之间");
        String agent = actor.agent(kind);
        upstream.requireAgent(actor, agent);
        String path = "?agent_id=" + agent + "&limit=" + limit + "&order=desc" + (after == null ? "" : "&after=" + after);
        JsonNode page = upstream.request(actor, "GET", path, null, null);
        var items = new ArrayList<Work>();
        for (JsonNode item : page.path("data")) {
            if (agent.equals(item.path("agent").path("id").asText()) && !item.path("yuxi").path("archived").asBoolean())
                items.add(summary(actor, item));
        }
        String next = page.path("has_more").asBoolean() ? page.path("last_id").asText(null) : null;
        return new Creation.Page(items, next);
    }

    private Work summary(Actor actor, JsonNode session) {
        Kind kind = actor.kind(session.path("agent").path("id").asText());
        if (session.path("yuxi").path("archived").asBoolean()) throw new ServiceException(404, "作品已归档");
        return new Work(UUID.fromString(session.path("id").asText()), kind, session.path("yuxi").path("title").asText(""),
                session.path("created_at").asDouble(), session.path("status").asText("idle"), "", null, null);
    }

    private Work authorized(Actor actor, UUID workId) {
        Work work = summary(actor, upstream.request(actor, "GET", "/" + workId, null, null));
        upstream.requireAgent(actor, actor.agent(work.kind()));
        return work;
    }

    public Work read(Actor actor, UUID id) {
        Work work = authorized(actor, id);
        JsonNode turns = upstream.request(actor, "GET", "/" + id + "/turns?order=asc&limit=1", null, null).path("data");
        if (!turns.isArray() || turns.isEmpty())
            return new Work(id, work.kind(), work.title(), work.createdAt(), "queued", "", null, null);
        // Each work is its original input/turn, including after reconnect or a later visit.
        UUID turnId = UUID.fromString(turns.get(0).path("id").asText());
        JsonNode turn = upstream.request(actor, "GET", "/" + id + "/turns/" + turnId, null, null);
        StringBuilder text = new StringBuilder();
        for (JsonNode item : turn.path("yuxi").path("output")) {
            if (!"message".equals(item.path("type").asText()) || !"assistant".equals(item.path("role").asText())) continue;
            for (JsonNode part : item.path("content")) {
                if ("output_text".equals(part.path("type").asText())) text.append(part.path("text").asText(""));
            }
        }
        JsonNode usage = turn.path("yuxi").path("usage");
        if (!usage.isObject()) usage = turn.path("usage");
        return new Work(id, work.kind(), work.title(), work.createdAt(), turn.path("status").asText(),
                text.toString(), tokenCount(usage, "input_tokens"), tokenCount(usage, "output_tokens"));
    }

    private static Long tokenCount(JsonNode usage, String key) {
        return usage.path(key).isIntegralNumber() ? usage.path(key).longValue() : null;
    }

    public void cancel(Actor actor, UUID id, UUID intent) {
        authorized(actor, id);
        upstream.request(actor, "POST", "/" + id + "/events", Map.of("events", java.util.List.of(
                Map.of("type", "agent.session.input.cancel"))), "cancel-creation-" + intent);
    }

    public void archive(Actor actor, UUID id) {
        Work work = read(actor, id);
        if (!Set.of("completed", "failed", "cancelled").contains(work.status()))
            throw new ServiceException(409, "请先停止生成后再归档");
        upstream.request(actor, "POST", "/" + id + "/archive", null, null);
    }

    public void stream(Actor actor, UUID id, String cursor, HttpServletResponse response) throws IOException {
        Work initial = read(actor, id);
        if (cursor != null && (cursor.length() > 512 || cursor.chars().anyMatch(c -> c < 33 || c > 126)))
            throw new ServiceException(400, "事件游标格式错误");
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");
        response.flushBuffer();
        if (FINISHED.contains(initial.status())) {
            frame(response, "result", "", initial);
            return;
        }
        try {
            upstream.events(actor, "/" + id + "/events", cursor, (position, event) -> {
                String type = event.path("type").asText();
                if ("agent.session.turn.output_text.delta".equals(type)) {
                    frame(response, "delta", position, Map.of("text", event.path("delta").asText("")));
                } else if (Set.of("agent.session.turn.completed", "agent.session.turn.failed", "agent.session.turn.cancelled",
                        "agent.session.turn.requires_action", "yuxi.session.resync").contains(type)) {
                    frame(response, "result", position, read(actor, id));
                    return false;
                }
                return true;
            });
        } catch (ServiceException e) {
            frame(response, "fault", "", Map.of("code", e.getCode(), "message", e.getMessage()));
        }
    }

    private void frame(HttpServletResponse response, String name, String id, Object data) throws IOException {
        String prefix = id.isEmpty() ? "" : "id: " + id + "\n";
        String block = prefix + "event: " + name + "\ndata: " + json.writeValueAsString(data) + "\n\n";
        response.getOutputStream().write(block.getBytes(StandardCharsets.UTF_8));
        response.flushBuffer();
    }
}
