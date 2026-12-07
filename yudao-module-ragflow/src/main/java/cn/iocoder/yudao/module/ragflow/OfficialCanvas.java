package cn.iocoder.yudao.module.ragflow;

import static cn.iocoder.yudao.module.ragflow.RagflowProperties.Scope;

import cn.iocoder.yudao.framework.common.exception.ServiceException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.stereotype.Component;

import java.util.*;

/**
 * The React editor receives a design document only. Engine credentials and run state stay
 * server-side.
 */
@Component
public class OfficialCanvas {
    private final ObjectMapper json;
    private static final Set<String> CONTROL =
            Set.of(
                    "Begin",
                    "Message",
                    "Switch",
                    "Loop",
                    "LoopItem",
                    "ExitLoop",
                    "Iteration",
                    "IterationItem",
                    "VariableAssigner",
                    "VariableAggregator",
                    "ListOperations",
                    "DataOperations",
                    "StringTransform",
                    "Categorize",
                    "Agent",
                    "Retrieval",
                    "Invoke");
    private static final Set<String> SECRET =
            Set.of(
                    "apikey",
                    "authorization",
                    "headers",
                    "bearertoken",
                    "clientsecret",
                    "password",
                    "privatekey",
                    "accesstoken",
                    "refreshtoken",
                    "authheaders");
    private static final Set<String> UI_ONLY = Set.of("Tool", "Note");
    private static final String MARKER = "_yudao_official";

    public OfficialCanvas(ObjectMapper json) {
        this.json = json;
    }

    Set<String> permittedMemories(JsonNode trusted, Scope scope) {
        var result = new HashSet<>(scope.binding().getMemoryIds());
        trusted.path("components")
                .forEach(n -> params(n).path("memory_ids").forEach(v -> result.add(v.asText())));
        return result;
    }

    public boolean authored(JsonNode dsl) {
        return dsl.path(MARKER).asBoolean();
    }

    public ObjectNode view(JsonNode stored, Scope scope, Set<String> models) {
        return normalize(stored, stored, scope, models, true);
    }

    public ObjectNode save(JsonNode submitted, JsonNode original, Scope scope, Set<String> models) {
        ObjectNode result = normalize(submitted, original, scope, models, false);
        result.put(MARKER, true);
        return result;
    }

    public ObjectNode execute(JsonNode document, Scope scope, Set<String> models) {
        var executable = normalize(document, document, scope, models, false);
        executable
                .path("components")
                .fields()
                .forEachRemaining(
                        entry -> {
                            var component = entry.getValue();
                            if ("Invoke".equals(type(component))) {
                                String code =
                                        registeredTool(
                                                document.path("components").path(entry.getKey()),
                                                scope);
                                String token = scope.binding().getTools().get(code).bearerToken();
                                if (token != null && !token.isBlank())
                                    object(params(component))
                                            .putObject("headers")
                                            .put("Authorization", "Bearer " + token);
                            }
                        });
        return executable;
    }

    private static ServiceException bad(String msg) {
        return new ServiceException(400, msg);
    }

    private static void require(boolean v, String msg) {
        if (!v) throw bad(msg);
    }

    private static ObjectNode object(JsonNode v) {
        if (!(v instanceof ObjectNode o)) throw bad("工作流缺少有效的节点配置");
        return o;
    }

    private static String type(JsonNode component) {
        return component.path("obj").path("component_name").asText();
    }

    private static JsonNode params(JsonNode component) {
        return component.path("obj").path("params");
    }

    private ObjectNode normalize(
            JsonNode source,
            JsonNode original,
            Scope scope,
            Set<String> models,
            boolean publicView) {
        require(
                source != null && source.isObject() && source.toString().length() <= 2_000_000,
                "工作流过大或格式不正确");
        var components = object(source.path("components"));
        require(
                components.size() > 0
                        && components.size() <= 256
                        && "Begin".equals(type(components.path("begin"))),
                "工作流需要开始节点，最多支持 256 个节点");
        var result = json.createObjectNode();
        var graph = object(source.path("graph"));
        require(
                graph.path("nodes").isArray()
                        && graph.path("edges").isArray()
                        && graph.path("nodes").size() <= 512
                        && graph.path("edges").size() <= 1024,
                "画布结构不正确");
        var allowedMemories = permittedMemories(original, scope);
        var safeComponents = result.putObject("components");
        components
                .fields()
                .forEachRemaining(
                        e -> {
                            var id = e.getKey();
                            var input = object(e.getValue());
                            var kind = type(input);
                            require(id.matches("[A-Za-z][A-Za-z0-9:_-]{0,126}"), "节点标识无效");
                            require(CONTROL.contains(kind), "此节点尚未接入租户资源校验：" + kind);
                            var clean = json.createObjectNode();
                            for (String name : List.of("upstream", "downstream", "parent_id"))
                                if (input.has(name)) clean.set(name, input.get(name).deepCopy());
                            var obj = clean.putObject("obj");
                            obj.put("component_name", kind);
                            var config =
                                    checkedParams(
                                            kind,
                                            params(input),
                                            original.path("components").path(id),
                                            scope,
                                            models,
                                            allowedMemories,
                                            publicView);
                            obj.set("params", config);
                            safeComponents.set(id, clean);
                        });
        var cleanGraph = result.putObject("graph");
        var nodes = cleanGraph.putArray("nodes");
        var visualIds = new HashSet<String>();
        for (var input : graph.path("nodes")) {
            var id = input.path("id").asText();
            String kind = input.path("data").path("label").asText();
            require(
                    visualIds.add(id) && id.matches("[A-Za-z][A-Za-z0-9:_-]{0,126}"),
                    "画布节点标识无效或重复");
            boolean executable = components.has(id);
            require(
                    executable ? kind.equals(type(components.path(id))) : UI_ONLY.contains(kind),
                    "画布与执行节点类型不一致");
            var n = nodes.addObject();
            for (String k :
                    List.of(
                            "id",
                            "type",
                            "position",
                            "width",
                            "height",
                            "parentId",
                            "extent",
                            "style",
                            "dragHandle",
                            "expandParent",
                            "zIndex")) if (input.has(k)) n.set(k, sanitized(input.get(k)));
            var data = n.putObject("data");
            data.put("label", kind);
            data.put("name", input.path("data").path("name").asText(kind));
            var form = input.path("data").path("form");
            if ("Invoke".equals(kind)) data.set("form", toolForBrowser(id, original, scope));
            else if (form.isObject() && executable)
                data.set(
                        "form",
                        checkedParams(
                                kind,
                                form,
                                original.path("components").path(id),
                                scope,
                                models,
                                allowedMemories,
                                true));
            else if (form.isObject()) data.set("form", sanitized(form));
        }
        components
                .fieldNames()
                .forEachRemaining(id -> require(visualIds.contains(id), "执行节点缺少画布位置"));
        var edges = cleanGraph.putArray("edges");
        for (var edge : graph.path("edges")) {
            require(
                    visualIds.contains(edge.path("source").asText())
                            && visualIds.contains(edge.path("target").asText()),
                    "连线引用的节点不存在");
            var safe = edges.addObject();
            for (String k :
                    List.of(
                            "id",
                            "source",
                            "target",
                            "sourceHandle",
                            "targetHandle",
                            "type",
                            "markerEnd",
                            "data",
                            "label",
                            "zIndex")) if (edge.has(k)) safe.set(k, sanitized(edge.get(k)));
        }
        for (String k : List.of("globals", "variables"))
            if (source.has(k)) result.set(k, sanitized(source.get(k)));
        result.putArray("history");
        result.putArray("messages");
        result.putArray("path");
        result.putArray("retrieval");
        return result;
    }

    private ObjectNode checkedParams(
            String kind,
            JsonNode input,
            JsonNode original,
            Scope scope,
            Set<String> models,
            Set<String> memories,
            boolean publicView) {
        var p = object(input).deepCopy();
        if ("Invoke".equals(kind)) {
            String key = registeredTool(original, scope);
            if (publicView) return publicTool(key);
            String submitted = p.path("url").asText();
            require(
                    submitted.equals(publicTool(key).path("url").asText())
                            || submitted.equals(params(original).path("url").asText()),
                    "业务接口绑定由服务端管理");
            var bound = object(params(original)).deepCopy();
            bound.remove("headers");
            return bound;
        }
        p = (ObjectNode) sanitized(p);
        if ("Begin".equals(kind)) {
            require(
                    Set.of("", "conversational").contains(p.path("mode").asText()),
                    "当前工作台只开放对话触发模式");
            ObjectNode inputs = p.withObject("/inputs");
            inputs.set(
                    "business_subject",
                    json.createObjectNode()
                            .put("name", "business_subject")
                            .put("type", "line")
                            .put("optional", true));
        }
        if ("Agent".equals(kind) || "Categorize".equals(kind)) {
            String model = p.path("llm_id").asText("");
            require(model.isBlank() || models.contains(model), "模型不属于当前工作区");
            for (var m : p.path("mcp"))
                require(
                        m.isTextual() && scope.binding().getMcpIds().contains(m.asText()),
                        "MCP 服务未授权");
            for (var t : p.path("tools")) {
                require("Retrieval".equals(t.path("component_name").asText()), "此工具需要单独登记");
                var config = object(t.path("params"));
                require(!"memory".equals(config.path("retrieval_from").asText()), "记忆检索请使用专门的检索节点");
                checkDataset(config, scope);
            }
        }
        if ("Retrieval".equals(kind) && !"memory".equals(p.path("retrieval_from").asText()))
            checkDataset(p, scope);
        var ids = p.path("memory_ids");
        if ("memory".equals(p.path("retrieval_from").asText())
                || (ids.isArray() && !ids.isEmpty())) {
            require(ids.isArray() && !ids.isEmpty(), "请选择已授权的记忆库");
            for (var id : ids) require(id.isTextual() && memories.contains(id.asText()), "记忆库未授权");
            p.put("user_id", "{begin@business_subject}");
        }
        if ("Loop".equals(kind)) {
            int maximum = p.path("maximum_loop_count").asInt(10);
            require(maximum >= 1 && maximum <= 100, "循环次数必须在 1–100 之间");
        }
        return p;
    }

    private void checkDataset(ObjectNode params, Scope s) {
        for (String key : List.of("dataset_ids", "kb_ids")) {
            for (JsonNode id : params.path(key))
                require(
                        id.isTextual() && s.binding().getDatasetId().equals(id.asText()),
                        "知识库不属于当前绑定");
        }
        params.remove("kb_ids");
        params.putArray("dataset_ids").add(s.binding().getDatasetId());
    }

    private String registeredTool(JsonNode original, Scope s) {
        require("Invoke".equals(type(original)), "请先在工作台登记并绑定业务接口");
        String url = params(original).path("url").asText();
        return s.binding().getTools().entrySet().stream()
                .filter(
                        e ->
                                url.equals(e.getValue().url())
                                        && StudioGraph.registeredToolSettings(
                                                params(original), e.getValue()))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElseThrow(() -> bad("业务接口未登记"));
    }

    private ObjectNode toolForBrowser(String id, JsonNode original, Scope s) {
        return publicTool(registeredTool(original.path("components").path(id), s));
    }

    private ObjectNode publicTool(String key) {
        var p =
                json.createObjectNode()
                        .put("url", "https://workspace.invalid/tools/" + key)
                        .put("method", "GET");
        p.putArray("variables");
        p.putObject("outputs").putObject("result").put("type", "string");
        return p;
    }

    private JsonNode sanitized(JsonNode n) {
        if (n.isObject()) {
            var out = json.createObjectNode();
            n.fields()
                    .forEachRemaining(
                            e -> {
                                if (!SECRET.contains(
                                        e.getKey()
                                                .replace("_", "")
                                                .replace("-", "")
                                                .toLowerCase(Locale.ROOT)))
                                    out.set(e.getKey(), sanitized(e.getValue()));
                            });
            return out;
        }
        if (n.isArray()) {
            ArrayNode a = json.createArrayNode();
            n.forEach(v -> a.add(sanitized(v)));
            return a;
        }
        if (n.isTextual() && n.asText().regionMatches(true, 0, "Bearer ", 0, 7))
            return json.getNodeFactory().textNode("");
        return n.deepCopy();
    }
}
