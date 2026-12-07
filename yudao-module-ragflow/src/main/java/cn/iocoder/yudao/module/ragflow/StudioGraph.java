package cn.iocoder.yudao.module.ragflow;

import static cn.iocoder.yudao.module.ragflow.RagflowProperties.Scope;

import cn.iocoder.yudao.framework.common.exception.ServiceException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;

/**
 * Maps a validated, tenant-scoped editing model to the engine's runtime components and visual
 * graph.
 */
@Component
public class StudioGraph {
    public record Node(
            String id, String kind, String name, double x, double y, ObjectNode fields) {}

    public record Edge(String source, String target, String port) {}

    public record Graph(List<Node> nodes, List<Edge> edges, String readOnlyReason) {}

    private static final Set<String> KINDS =
            Set.of("Begin", "Agent", "Retrieval", "Message", "Switch", "Invoke");
    private static final Pattern VAR =
            Pattern.compile("\\{([^{}\\s]*(?:@|sys\\.|env\\.)[^{}\\s]*)}");
    private final ObjectMapper json;

    public StudioGraph(ObjectMapper json) {
        this.json = json;
    }

    public Graph initial(String type) {
        var begin = node("begin", "Begin", "开始", 40, 150);
        var end = node("Message:Reply", "Message", "回复", 650, 150);
        if ("reply".equals(type)) {
            end.fields().put("text", "已收到：{sys.query}");
            return new Graph(
                    List.of(begin, end), List.of(new Edge(begin.id(), end.id(), "next")), "");
        }
        var agent = node("Agent:Guide", "Agent", "知识助手", 350, 150);
        agent.fields()
                .put("prompt", "请先检索本机构知识库，再根据查到的资料用中文回答并注明来源。资料未说明时如实告知。")
                .put("knowledge", true)
                .put("topN", 5)
                .put("model", "");
        end.fields().put("text", "{Agent:Guide@content}");
        return new Graph(
                List.of(begin, agent, end),
                List.of(
                        new Edge(begin.id(), agent.id(), "next"),
                        new Edge(agent.id(), end.id(), "next")),
                "");
    }

    private Node node(String id, String kind, String name, double x, double y) {
        return new Node(id, kind, name, x, y, json.createObjectNode());
    }

    public Graph read(JsonNode dsl, Scope s) {
        var nodes = new ArrayList<Node>();
        var edges = new ArrayList<Edge>();
        var blocked = new LinkedHashSet<String>();
        var visual = new HashMap<String, JsonNode>();
        dsl.path("graph").path("nodes").forEach(n -> visual.put(n.path("id").asText(), n));
        dsl.path("components")
                .fields()
                .forEachRemaining(
                        entry -> {
                            String id = entry.getKey();
                            JsonNode component = entry.getValue(),
                                    obj = component.path("obj"),
                                    p = obj.path("params");
                            String kind = obj.path("component_name").asText();
                            JsonNode ui = visual.getOrDefault(id, json.createObjectNode());
                            var n =
                                    node(
                                            id,
                                            kind,
                                            ui.path("data").path("name").asText(kind),
                                            ui.path("position")
                                                    .path("x")
                                                    .asDouble(40 + nodes.size() * 270),
                                            ui.path("position").path("y").asDouble(150));
                            ObjectNode f = n.fields();
                            switch (kind) {
                                case "Begin" -> {
                                    String mode =
                                            p.path("mode")
                                                    .asText(
                                                            ui.path("data")
                                                                    .path("form")
                                                                    .path("mode")
                                                                    .asText("conversational"));
                                    if (!mode.isBlank() && !"conversational".equals(mode))
                                        blocked.add("其他触发模式");
                                    p.path("inputs")
                                            .fields()
                                            .forEachRemaining(
                                                    i -> {
                                                        if (!"business_subject".equals(i.getKey())
                                                                && !i.getValue()
                                                                        .path("optional")
                                                                        .asBoolean())
                                                            blocked.add("自定义必填输入");
                                                    });
                                }
                                case "Agent" -> {
                                    f.put("prompt", p.path("sys_prompt").asText())
                                            .put("model", p.path("llm_id").asText());
                                    JsonNode tools = p.path("tools");
                                    if (!p.path("mcp").isEmpty() || tools.size() > 1)
                                        blocked.add("扩展工具组");
                                    boolean knowledge =
                                            tools.size() == 1
                                                    && "Retrieval"
                                                            .equals(
                                                                    tools.path(0)
                                                                            .path("component_name")
                                                                            .asText());
                                    if (!tools.isEmpty() && !knowledge) blocked.add("自定义 Agent 工具");
                                    JsonNode tool = tools.path(0).path("params");
                                    if (knowledge
                                            && (!"dataset"
                                                            .equals(
                                                                    tool.path("retrieval_from")
                                                                            .asText("dataset"))
                                                    || !ownDataset(tool, s))) blocked.add("额外知识来源");
                                    f.put("knowledge", knowledge)
                                            .put("topN", tool.path("top_n").asInt(5));
                                }
                                case "Retrieval" -> {
                                    boolean memory =
                                            "memory".equals(p.path("retrieval_from").asText());
                                    if (!memory && !ownDataset(p, s)) blocked.add("额外知识来源");
                                    f.put("source", memory ? "memory" : "dataset")
                                            .put("topN", p.path("top_n").asInt(5))
                                            .put(
                                                    "threshold",
                                                    p.path("similarity_threshold").asDouble(0.15));
                                }
                                case "Message" -> {
                                    JsonNode content = p.path("content");
                                    if (content.isArray()
                                            && (content.size() > 1
                                                    || (content.size() == 1
                                                            && !content.get(0).isTextual())))
                                        blocked.add("多段或富文本消息模板");
                                    f.put(
                                                    "text",
                                                    content.isArray()
                                                            ? content.path(0).asText()
                                                            : content.asText())
                                            .put("remember", !p.path("memory_ids").isEmpty());
                                }
                                case "Switch" -> {
                                    JsonNode condition = p.path("conditions").path(0);
                                    JsonNode item = condition.path("items").path(0);
                                    if (p.path("conditions").size() != 1
                                            || condition.path("items").size() != 1
                                            || !"sys.query".equals(item.path("cpn_id").asText())
                                            || !"contains".equals(item.path("operator").asText())
                                            || condition.path("to").size() > 1
                                            || p.path("end_cpn_ids").size() > 1)
                                        blocked.add("高级条件表达式");
                                    f.put("contains", item.path("value").asText());
                                }
                                case "Invoke" -> {
                                    String key =
                                            s.binding().getTools().entrySet().stream()
                                                    .filter(
                                                            i ->
                                                                    i.getValue()
                                                                            .url()
                                                                            .equals(
                                                                                    p.path("url")
                                                                                            .asText()))
                                                    .map(Map.Entry::getKey)
                                                    .findFirst()
                                                    .orElse("");
                                    if (key.isEmpty()
                                            || !registeredToolSettings(
                                                    p, s.binding().getTools().get(key)))
                                        blocked.add("未登记的业务接口");
                                    f.put("tool", key);
                                }
                                default -> blocked.add(kind);
                            }
                            nodes.add(n);
                            component
                                    .path("downstream")
                                    .forEach(
                                            target -> {
                                                String port =
                                                        "Switch".equals(kind)
                                                                ? (contains(
                                                                                p.path(
                                                                                        "end_cpn_ids"),
                                                                                target.asText())
                                                                        ? "no"
                                                                        : "yes")
                                                                : "next";
                                                edges.add(new Edge(id, target.asText(), port));
                                            });
                        });
        String reason = blocked.isEmpty() ? "" : "该图包含尚未开放编辑的配置：" + String.join("、", blocked);
        return new Graph(nodes, edges, reason);
    }

    private static boolean contains(JsonNode array, String id) {
        return StreamSupport.stream(array.spliterator(), false)
                .anyMatch(n -> id.equals(n.asText()));
    }

    private static boolean ownDataset(JsonNode p, Scope s) {
        JsonNode ids = p.has("dataset_ids") ? p.path("dataset_ids") : p.path("kb_ids");
        return ids.isEmpty()
                || (ids.size() == 1 && s.binding().getDatasetId().equals(ids.path(0).asText()));
    }

    static boolean registeredToolSettings(JsonNode p, RagflowProperties.BusinessTool tool) {
        if (tool == null
                || !"GET".equalsIgnoreCase(p.path("method").asText())
                || !p.path("proxy").asText("").isBlank()) return false;
        JsonNode headers = p.path("headers");
        if (headers.isObject()
                && (headers.size() > 1 || (headers.size() == 1 && !headers.has("Authorization"))))
            return false;
        if (headers.isTextual()
                && !headers.asText().isBlank()
                && !"{}".equals(headers.asText().strip())) return false;
        JsonNode vars = p.path("variables");
        if (vars.size() != 2) return false;
        boolean question = false, subject = false;
        for (JsonNode var : vars) {
            String key = var.path("key").asText(), ref = var.path("ref").asText();
            if (tool.queryParameter().equals(key) && "sys.query".equals(ref)) question = true;
            if ("business_subject".equals(key) && "begin@business_subject".equals(ref))
                subject = true;
        }
        return question && subject;
    }

    public ObjectNode compile(
            JsonNode base, Graph graph, Scope s, Set<String> models, boolean executable) {
        if (base != null && !read(base, s).readOnlyReason().isEmpty()) throw bad("暂不支持无损编辑这个工作流");
        if (graph == null
                || graph.nodes() == null
                || graph.edges() == null
                || graph.nodes().isEmpty()
                || graph.nodes().size() > 80
                || graph.edges().size() > 160) throw bad("画布节点或连线无效");
        var byId = new LinkedHashMap<String, Node>();
        for (Node n : graph.nodes()) {
            if (n == null
                    || n.id() == null
                    || !n.id().matches("[A-Za-z][A-Za-z0-9:_-]{0,95}")
                    || n.kind() == null
                    || !KINDS.contains(n.kind())
                    || (!"begin".equals(n.id()) && !n.id().startsWith(n.kind() + ":"))
                    || "Begin".equals(n.kind()) != "begin".equals(n.id())
                    || n.fields() == null
                    || n.name() == null
                    || n.name().isBlank()
                    || n.name().length() > 90
                    || !Double.isFinite(n.x())
                    || !Double.isFinite(n.y())
                    || Math.abs(n.x()) > 100000
                    || Math.abs(n.y()) > 100000
                    || byId.put(n.id(), n) != null) throw bad("节点类型、标识、名称或坐标无效");
        }
        if (!byId.containsKey("begin")) throw bad("工作流需要一个开始节点");
        var outgoing = new HashMap<String, List<Edge>>();
        var incoming = new HashMap<String, List<String>>();
        var ports = new HashSet<String>();
        for (Edge e : graph.edges()) {
            if (e == null
                    || !byId.containsKey(e.source())
                    || !byId.containsKey(e.target())
                    || "begin".equals(e.target())
                    || e.source().equals(e.target())) throw bad("连线端点无效");
            Node from = byId.get(e.source());
            if ("Message".equals(from.kind())
                    || e.port() == null
                    || !("Switch".equals(from.kind()) ? Set.of("yes", "no") : Set.of("next"))
                            .contains(e.port())
                    || !ports.add(e.source() + "/" + e.port())) throw bad("一个输出端只能连接一个后续节点");
            outgoing.computeIfAbsent(e.source(), k -> new ArrayList<>()).add(e);
            incoming.computeIfAbsent(e.target(), k -> new ArrayList<>()).add(e.source());
        }
        var sorted = new LinkedHashSet<String>();
        var visiting = new HashSet<String>();
        for (String id : byId.keySet()) walk(id, outgoing, visiting, sorted);
        if (executable) {
            var reachable = new HashSet<String>();
            walk("begin", outgoing, new HashSet<>(), reachable);
            if (reachable.size() != byId.size()) throw bad("请连接所有节点后再运行或发布");
            for (Node n : byId.values()) {
                int expected = "Message".equals(n.kind()) ? 0 : "Switch".equals(n.kind()) ? 2 : 1;
                if (outgoing.getOrDefault(n.id(), List.of()).size() != expected)
                    throw bad("请补全“" + n.name() + "”的连线");
                String content =
                        "Message".equals(n.kind())
                                ? n.fields().path("text").asText()
                                : n.fields().path("prompt").asText();
                var refs = VAR.matcher(content);
                Set<String> upstream = new HashSet<>();
                collectParents(n.id(), incoming, upstream);
                while (refs.find()) {
                    String ref = refs.group(1);
                    int index = ref.indexOf('@');
                    if (index < 0) continue;
                    String id = ref.substring(0, index), output = ref.substring(index + 1);
                    Node parent = byId.get(id);
                    String expectedOutput =
                            parent == null
                                    ? ""
                                    : switch (parent.kind()) {
                                        case "Begin" -> "query";
                                        case "Agent", "Message" -> "content";
                                        case "Retrieval" -> "formalized_content";
                                        case "Invoke" -> "result";
                                        default -> "";
                                    };
                    if (!upstream.contains(id) || !expectedOutput.equals(output))
                        throw bad("“" + n.name() + "”引用的变量不是其上游输出");
                }
            }
        }

        ObjectNode dsl =
                base instanceof ObjectNode original ? original.deepCopy() : json.createObjectNode();
        ObjectNode components = json.createObjectNode();
        ObjectNode drawing =
                dsl.path("graph") instanceof ObjectNode o ? o.deepCopy() : json.createObjectNode();
        ArrayNode visualNodes = drawing.putArray("nodes"), visualEdges = drawing.putArray("edges");
        var oldVisual = new HashMap<String, JsonNode>();
        dsl.path("graph").path("nodes").forEach(n -> oldVisual.put(n.path("id").asText(), n));
        for (Node n : byId.values()) {
            var original = dsl.path("components").path(n.id());
            ObjectNode part =
                    original instanceof ObjectNode o ? o.deepCopy() : json.createObjectNode();
            ObjectNode params =
                    original.path("obj").path("params") instanceof ObjectNode o
                            ? o.deepCopy()
                            : json.createObjectNode();
            List<Edge> next = outgoing.getOrDefault(n.id(), List.of());
            configure(n, params, s, models, next, byId, executable);
            ObjectNode obj = part.withObject("/obj");
            obj.put("component_name", n.kind());
            obj.set("params", params);
            part.set("upstream", json.valueToTree(incoming.getOrDefault(n.id(), List.of())));
            part.set("downstream", json.valueToTree(next.stream().map(Edge::target).toList()));
            components.set(n.id(), part);
            ObjectNode visual =
                    oldVisual.get(n.id()) instanceof ObjectNode o
                            ? o.deepCopy()
                            : json.createObjectNode();
            visual.put("id", n.id()).put("type", n.kind().toLowerCase(Locale.ROOT) + "Node");
            visual.putObject("position").put("x", n.x()).put("y", n.y());
            var meta = visual.withObject("/data");
            meta.put("label", n.kind()).put("name", n.name());
            ObjectNode form =
                    meta.path("form") instanceof ObjectNode o
                            ? o.deepCopy()
                            : json.createObjectNode();
            form.setAll(params);
            meta.set("form", form);
            visualNodes.add(visual);
        }
        for (Edge e : graph.edges()) {
            ObjectNode link = visualEdges.addObject();
            link.put("id", e.source() + "-" + e.port() + "-" + e.target())
                    .put("source", e.source())
                    .put("target", e.target())
                    .put("sourceHandle", "next".equals(e.port()) ? "start" : e.port())
                    .put("targetHandle", "end");
        }
        // Preserve visual-only notes and the existing RAGFlow tool decorations when their owner
        // survives.
        Set<String> kept = new HashSet<>(byId.keySet());
        for (JsonNode edge : dsl.path("graph").path("edges")) {
            String from = edge.path("source").asText(), to = edge.path("target").asText();
            String owner = byId.containsKey(from) ? from : to,
                    tool = owner.equals(from) ? to : from;
            if (tool.startsWith("Tool:")
                    && byId.containsKey(owner)
                    && byId.get(owner).fields().path("knowledge").asBoolean()
                    && oldVisual.containsKey(tool)) {
                kept.add(tool);
                visualEdges.add(edge.deepCopy());
            }
        }
        oldVisual.forEach(
                (id, n) -> {
                    if (id.startsWith("Note:") || (kept.contains(id) && !byId.containsKey(id)))
                        visualNodes.add(n.deepCopy());
                });
        dsl.set("components", components);
        dsl.set("graph", drawing);
        if (!dsl.has("globals"))
            dsl.set(
                    "globals",
                    json.valueToTree(
                            Map.of(
                                    "sys.query",
                                    "",
                                    "sys.files",
                                    List.of(),
                                    "sys.user_id",
                                    "",
                                    "sys.conversation_turns",
                                    0)));
        for (String key : List.of("history", "messages", "path", "retrieval")) dsl.putArray(key);
        return dsl;
    }

    private void configure(
            Node n,
            ObjectNode p,
            Scope s,
            Set<String> models,
            List<Edge> next,
            Map<String, Node> nodes,
            boolean executable) {
        ObjectNode f = n.fields();
        switch (n.kind()) {
            case "Begin" -> {
                p.put("mode", "conversational");
                p.withObject("/inputs")
                        .set(
                                "business_subject",
                                json.valueToTree(
                                        Map.of(
                                                "key",
                                                "business_subject",
                                                "name",
                                                "业务身份",
                                                "type",
                                                "line",
                                                "optional",
                                                true,
                                                "value",
                                                "")));
            }
            case "Agent" -> {
                String prompt = checkedText(f.path("prompt").asText(""), 12000, nodes);
                String model = f.path("model").asText("");
                if (!model.isEmpty() && !models.contains(model)) throw bad("模型不在当前租户的模型目录中");
                if (executable && prompt.isBlank()) throw bad("请填写助手的系统提示词");
                p.put("sys_prompt", prompt).put("llm_id", model);
                if (!p.has("prompts"))
                    p.set(
                            "prompts",
                            json.valueToTree(
                                    List.of(Map.of("role", "user", "content", "{sys.query}"))));
                if (!p.has("max_rounds")) p.put("max_rounds", 5);
                if (!p.has("message_history_window_size")) p.put("message_history_window_size", 8);
                ObjectNode previous =
                        p.path("tools").path(0) instanceof ObjectNode o
                                ? o.deepCopy()
                                : json.createObjectNode();
                ArrayNode tools = p.putArray("tools");
                if (f.path("knowledge").asBoolean()) {
                    previous.put("component_name", "Retrieval").put("name", "Retrieval");
                    if (!previous.has("id"))
                        previous.put(
                                "id", "Retrieval:" + n.id().substring(n.id().indexOf(':') + 1));
                    ObjectNode kp = previous.withObject("/params");
                    kp.put("retrieval_from", "dataset")
                            .set(
                                    "dataset_ids",
                                    json.valueToTree(List.of(s.binding().getDatasetId())));
                    kp.put("top_n", top(f));
                    kp.withObject("/outputs")
                            .withObject("/formalized_content")
                            .put("type", "string");
                    tools.add(previous);
                }
                p.putArray("mcp");
            }
            case "Retrieval" -> {
                boolean mem = "memory".equals(p.path("retrieval_from").asText());
                if ("memory".equals(f.path("source").asText()) != mem) throw bad("记忆来源须由服务端登记");
                if (mem) p.put("user_id", "{begin@business_subject}");
                else p.set("dataset_ids", json.valueToTree(List.of(s.binding().getDatasetId())));
                double threshold = f.path("threshold").asDouble(.15);
                if (threshold < 0 || threshold > 1 || !Double.isFinite(threshold))
                    throw bad("相似度阈值需在 0–1 之间");
                p.put("query", "{sys.query}")
                        .put("retrieval_from", mem ? "memory" : "dataset")
                        .put("top_n", top(f))
                        .put("similarity_threshold", threshold);
                p.withObject("/outputs").withObject("/formalized_content").put("type", "string");
            }
            case "Message" -> {
                String content = checkedText(f.path("text").asText(""), 16000, nodes);
                if (executable && content.isBlank()) throw bad("请填写回复文本或引用上游输出");
                p.set("content", json.valueToTree(List.of(content)));
                if (!p.path("memory_ids").isEmpty()) p.put("user_id", "{begin@business_subject}");
            }
            case "Switch" -> {
                String term = f.path("contains").asText("").strip();
                if (term.length() > 160 || (executable && term.isEmpty()))
                    throw bad("请填写条件关键词（至多 160 字）");
                var yes =
                        next.stream()
                                .filter(e -> "yes".equals(e.port()))
                                .map(Edge::target)
                                .toList();
                var no =
                        next.stream().filter(e -> "no".equals(e.port())).map(Edge::target).toList();
                p.set(
                        "conditions",
                        json.valueToTree(
                                List.of(
                                        Map.of(
                                                "items",
                                                List.of(
                                                        Map.of(
                                                                "cpn_id",
                                                                "sys.query",
                                                                "operator",
                                                                "contains",
                                                                "value",
                                                                term)),
                                                "logical_operator",
                                                "and",
                                                "to",
                                                yes))));
                p.set("end_cpn_ids", json.valueToTree(no));
            }
            case "Invoke" -> {
                var tool = s.binding().getTools().get(f.path("tool").asText());
                if (tool == null) throw bad("请选择当前租户已登记的业务接口");
                p.removeAll();
                p.put("url", tool.url())
                        .put("method", "GET")
                        .put("timeout", 15)
                        .put("datatype", "json")
                        .set(
                                "variables",
                                json.valueToTree(
                                        List.of(
                                                Map.of(
                                                        "key",
                                                        tool.queryParameter(),
                                                        "ref",
                                                        "sys.query"),
                                                Map.of(
                                                        "key",
                                                        "business_subject",
                                                        "ref",
                                                        "begin@business_subject"))));
                if (executable && tool.bearerToken() != null && !tool.bearerToken().isBlank())
                    p.putObject("headers").put("Authorization", "Bearer " + tool.bearerToken());
                p.withObject("/outputs").withObject("/result").put("type", "string");
            }
            default -> throw bad("不支持的节点类型");
        }
    }

    private int top(JsonNode f) {
        int n = f.path("topN").asInt(5);
        if (n < 1 || n > 50) throw bad("检索条数需在 1–50 之间");
        return n;
    }

    private String checkedText(String text, int limit, Map<String, Node> nodes) {
        if (text.length() > limit) throw bad("节点文本过长");
        var refs = VAR.matcher(text);
        while (refs.find()) {
            String ref = refs.group(1);
            if ("sys.query".equals(ref)) continue;
            int split = ref.indexOf('@');
            if (split < 1
                    || !nodes.containsKey(ref.substring(0, split))
                    || !Set.of("result", "content", "formalized_content", "query")
                            .contains(ref.substring(split + 1))) throw bad("只允许引用用户问题或画布节点的业务输出");
        }
        return text;
    }

    private void walk(
            String id, Map<String, List<Edge>> links, Set<String> visiting, Set<String> done) {
        if (done.contains(id)) return;
        if (!visiting.add(id)) throw bad("连线形成了循环");
        for (Edge e : links.getOrDefault(id, List.of())) walk(e.target(), links, visiting, done);
        visiting.remove(id);
        done.add(id);
    }

    private void collectParents(String id, Map<String, List<String>> incoming, Set<String> result) {
        for (String parent : incoming.getOrDefault(id, List.of()))
            if (result.add(parent)) collectParents(parent, incoming, result);
    }

    private static ServiceException bad(String text) {
        return new ServiceException(400, text);
    }
}
