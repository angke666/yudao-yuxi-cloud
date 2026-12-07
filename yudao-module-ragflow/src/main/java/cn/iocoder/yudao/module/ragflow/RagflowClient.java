package cn.iocoder.yudao.module.ragflow;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static cn.iocoder.yudao.module.ragflow.RagflowProperties.Scope;

@Component
public class RagflowClient {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(RagflowClient.class);
    private final RestClient http;
    private final ObjectMapper json;

    public RagflowClient(RagflowProperties properties, ObjectMapper json) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(90));
        this.http = RestClient.builder().baseUrl(properties.getBaseUrl().toString().replaceFirst("/+$", "") + "/api/v1")
                .requestFactory(factory).build();
        this.json = json;
    }

    public record Source(String documentId, String name, Integer page, String excerpt) {}
    public record Document(String id, String name, double progress, int chunks) {}
    public record Documents(long total, List<Document> items) {}
    public record Answer(String text, List<Source> sources) {}
    public record Step(String node, String kind, double seconds, boolean success) {}
    public record Model(String id, String name, String provider, String instance, List<String> types, boolean selected) {}
    @FunctionalInterface public interface TextSink { void accept(String text) throws IOException; }

    private HttpHeaders auth(Scope scope) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(scope.binding().getApiKey());
        return headers;
    }

    private JsonNode data(RestClient.RequestHeadersSpec<?> request) {
        return data(request, false);
    }

    private JsonNode data(RestClient.RequestHeadersSpec<?> request, boolean documentLookup) {
        return data(request, documentLookup, null);
    }

    private JsonNode data(RestClient.RequestHeadersSpec<?> request, boolean documentLookup, String inputFormNode) {
        try {
            JsonNode body = request.retrieve().body(JsonNode.class);
            if (body == null || !body.has("code")) throw new ServiceException(502, "AI 服务响应格式异常");
            int code = body.path("code").asInt(-1);
            if (inputFormNode != null && code == 102 &&
                    ("component has no params.inputs: " + inputFormNode).equals(body.path("message").asText())) {
                return json.createObjectNode();
            }
            if (code == 404 || (documentLookup && (code == 102 || code == 403)))
                throw new ServiceException(404, "资源不存在或未获授权");
            if (code != 0) throw new ServiceException(502, "AI 服务未完成操作（业务码 " + code + "）");
            return body.path("data");
        } catch (RestClientException e) {
            throw new ServiceException(502, "无法访问 AI 服务，请稍后再试");
        }
    }

    private RestClient.RequestBodySpec post(Scope s, String path) {
        return http.post().uri(path).headers(h -> h.addAll(auth(s)));
    }

    private JsonNode editorGet(Scope s, String path) {
        return data(http.get().uri(path).headers(h -> h.addAll(auth(s))));
    }

    private com.fasterxml.jackson.databind.node.ObjectNode editorFields(JsonNode item, String... fields) {
        var result = json.createObjectNode();
        for (String key : fields) if (item.has(key)) result.set(key, item.get(key).deepCopy());
        return result;
    }

    public com.fasterxml.jackson.databind.node.ObjectNode editorResources(Scope s, java.util.Set<String> memoryIds) {
        var result = json.createObjectNode();
        var models = result.putArray("/api/v1/models");
        editorGet(s, "/models").forEach(n -> models.add(editorFields(n,"instance_id","instance_name","instance_status",
                "model_id","model_type","name","provider_id","provider_name","rank","status","tenant_id","tenant_name")));
        var defaults = result.putObject("/api/v1/models/default").putArray("models");
        editorGet(s,"/models/default").path("models").forEach(n -> defaults.add(editorFields(n,"model_provider",
                "model_instance","model_name","model_id","model_type","enable")));
        var datasets = result.putArray("/api/v1/datasets");
        String own = s.binding().getDatasetId();
        JsonNode available = data(http.get().uri("/datasets?id={id}&page_size=1",own).headers(h -> h.addAll(auth(s))));
        for (var n : available) {
            if (!own.equals(n.path("id").asText())) continue;
            var visible = editorFields(n,"id","name","description","language","tenant_id","operator_permission","chunk_count","document_count");
            datasets.add(visible);
            result.set("/api/v1/datasets/"+own, visible);
        }
        var memories = result.putObject("/api/v1/memories");
        var memoryList = memories.putArray("memory_list");
        if (!memoryIds.isEmpty()) {
            for (var n:editorGet(s,"/memories").path("memory_list"))
                if(memoryIds.contains(n.path("id").asText())) {
                    var item = editorFields(n,"id","name","memory_type","description","operator_permission");
                    memoryList.add(item);
                    result.set("/api/v1/memories/"+n.path("id").asText(), item);
                }
        }
        memories.put("total_count",memoryList.size());
        var mcp = result.putObject("/api/v1/mcp/servers");
        var servers = mcp.putArray("mcp_servers");
        if (!s.binding().getMcpIds().isEmpty()) {
            JsonNode v=editorGet(s,"/mcp/servers");
            for (var n:v.isArray()?v:v.path("mcp_servers"))
                if(s.binding().getMcpIds().contains(n.path("id").asText())) servers.add(editorFields(n,"id","name","description"));
        }
        mcp.put("total",servers.size());
        var compilation = result.putObject("/api/v1/compilation-template-groups");
        var groups=compilation.putArray("groups");
        if (!s.binding().getCompilationGroupIds().isEmpty()) {
            for (var n:editorGet(s,"/compilation-template-groups").path("groups"))
                if(s.binding().getCompilationGroupIds().contains(n.path("id").asText()))
                    groups.add(editorFields(n,"id","name","description"));
        }
        compilation.put("total",groups.size());
        return result;
    }

    public JsonNode componentPreview(Scope s, String agent, String component, boolean formOnly, JsonNode arguments) {
        if (formOnly) {
            return data(http.get().uri("/agents/{agent}/components/{node}/input-form",agent,component)
                    .headers(h -> h.addAll(auth(s))), false, component);
        }
        var body = json.createObjectNode();
        body.set("params", arguments == null ? json.createObjectNode() : arguments);
        return data(http.post().uri("/agents/{agent}/components/{node}/debug", agent, component)
                .headers(h -> h.addAll(auth(s))).contentType(MediaType.APPLICATION_JSON).body(body));
    }

    public List<Model> models(Scope s) {
        JsonNode all = data(http.get().uri("/models").headers(h -> h.addAll(auth(s))));
        JsonNode defaults = data(http.get().uri("/models/default").headers(h -> h.addAll(auth(s))));
        var selected = new java.util.HashSet<String>();
        for (JsonNode model : defaults.path("models")) selected.add(model.path("model_id").asText());
        var result = new ArrayList<Model>();
        for (JsonNode model : all) {
            var types = new ArrayList<String>();
            JsonNode kind = model.path("model_type");
            if (kind.isArray()) kind.forEach(t -> types.add(t.asText()));
            else if (kind.isTextual()) types.add(kind.asText());
            String id = model.path("model_id").asText();
            result.add(new Model(id, model.path("name").asText(), model.path("provider_name").asText(),
                    model.path("instance_name").asText(), types, selected.contains(id)));
        }
        return result;
    }

    public JsonNode workflow(Scope s, String id) {
        return data(http.get().uri("/agents/{id}", id).headers(h -> h.addAll(auth(s))));
    }

    public String createWorkflow(Scope s, String name, String description, JsonNode dsl) {
        JsonNode result = data(post(s, "/agents").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("title", name, "description", description, "dsl", dsl)));
        String id = result.isTextual() ? result.asText() : result.path("id").asText();
        if (!id.matches("[A-Za-z0-9_-]{1,128}")) throw new ServiceException(502, "引擎未返回工作流编号");
        return id;
    }

    byte[] renderAnswerDocument(Scope scope, String text, AnswerDocument.Format format, java.util.UUID claim) {
        String agent = createWorkflow(scope, "私有文档导出-" + claim, "", AnswerDocument.graph(json, format));
        String session = null;
        try {
            session = newSession(scope, agent, scope.subject() + ":document:" + claim);
            return post(scope, "/agents/" + agent + "/run?session_id=" + session).accept(MediaType.TEXT_EVENT_STREAM)
                    .contentType(MediaType.APPLICATION_JSON).body(Map.of("user_input", AnswerDocument.input(text, format)))
                    .exchange((request,response) -> {
                        MediaType type = response.getHeaders().getContentType();
                        if (!response.getStatusCode().is2xxSuccessful() || type == null ||
                                !MediaType.TEXT_EVENT_STREAM.isCompatibleWith(type)) throw AnswerDocument.invalid();
                        return AnswerDocument.read(json,response.getBody(),format);
                    });
        } catch (RestClientException ex) {
            throw AnswerDocument.invalid();
        } finally {
            if (session != null) {
                try { data(http.delete().uri("/agents/{agent}/sessions/{session}",agent,session).headers(h -> h.addAll(auth(scope)))); }
                catch (RuntimeException failure) { LOG.warn("Could not retire the temporary document run for {}",agent); }
            }
            try { discardPreview(scope, agent); }
            catch (RuntimeException failure) { LOG.warn("Could not retire temporary document renderer {}", agent); }
        }
    }

    public void publishWorkflow(Scope s, String id, String name, String description, JsonNode dsl, long revision) {
        // RAGFlow 的发布接口在同一上游事务中写入画布和已发布版本。
        data(post(s, "/agents/" + id + "/publish").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("title", name, "description", description, "alias", "studio-" + revision, "dsl", dsl)));
    }

    /** Only used for the temporary, private execution copy created by a studio dry run. */
    public void discardPreview(Scope s, String id) {
        data(http.delete().uri("/agents/{id}", id).headers(h -> h.addAll(auth(s))));
    }

    public List<Source> retrieve(Scope s, String question) {
        JsonNode result = data(post(s, "/retrieval").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("dataset_ids", List.of(s.binding().getDatasetId()), "question", question,
                        "top_k", 8, "page_size", 8)));
        return sources(s, result.path("chunks"));
    }

    public String newSession(Scope s, String agent) {
        return newSession(s, agent, s.subject());
    }
    String newSession(Scope s, String agent, String subject) {
        JsonNode result = data(post(s, "/agents/" + agent + "/sessions")
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("user_id", subject)));
        String id = result.path("id").asText("");
        if (!id.matches("[A-Za-z0-9_-]{1,128}")) throw new ServiceException(502, "AI 服务未返回会话编号");
        return id;
    }

    public Answer run(Scope s, String agent, String session, String question, TextSink sink) {
        return run(s, agent, session, question, s.subject(), sink, step -> {});
    }
    public Answer runPublished(Scope s, String agent, String session, String question,
                               java.util.function.Consumer<Step> steps) {
        return run(s, agent, session, question, s.subject(), delta -> {}, steps);
    }
    Answer run(Scope s, String agent, String session, String question, String subject, TextSink sink,
               java.util.function.Consumer<Step> steps) {
        // 记忆的读写节点应绑定 Begin 的 business_subject；服务 Key 标识的调用者属于平台。
        var input = Map.of("business_subject", Map.of("type", "line", "value", subject));
        var payload = Map.of("agent_id", agent, "session_id", session, "user_id", subject,
                "inputs", input, "question", question, "stream", true);
        return post(s, "/agents/chat/completions").accept(MediaType.TEXT_EVENT_STREAM)
                .contentType(MediaType.APPLICATION_JSON).body(payload).exchange((req, res) -> {
                    MediaType type = res.getHeaders().getContentType();
                    if (!res.getStatusCode().is2xxSuccessful() || type == null || !MediaType.TEXT_EVENT_STREAM.isCompatibleWith(type))
                        throw new ServiceException(502, "AI 服务没有开始流式回答");
                    var text = new StringBuilder();
                    List<Source> sources = List.of();
                    long end = System.nanoTime() + Duration.ofMinutes(3).toNanos();
                    try (var reader = new BufferedReader(new InputStreamReader(res.getBody(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (System.nanoTime() > end) throw new IOException("AI stream timeout");
                            if (!line.startsWith("data:")) continue;
                            String frame = line.substring(5).strip();
                            if (frame.isEmpty() || frame.equals("[DONE]")) continue;
                            JsonNode event = json.readTree(frame);
                            if (event.path("code").asInt(0) != 0) throw new ServiceException(502, "AI 工作流运行失败");
                            JsonNode value = event.path("data");
                            switch (event.path("event").asText()) {
                                case "node_finished" -> steps.accept(new Step(value.path("component_id").asText(),
                                        value.path("component_type").asText(), value.path("elapsed_time").asDouble(),
                                        value.path("error").asText("").isBlank()));
                                case "message" -> {
                                    String delta = value.path("content").asText("");
                                    if (!delta.isEmpty()) { text.append(delta); sink.accept(delta); }
                                }
                                case "message_end" -> sources = sources(s, value.path("reference").path("chunks"));
                                case "workflow_finished" -> {
                                    if (value.hasNonNull("error") && !value.path("error").asText("").isBlank())
                                        throw new ServiceException(502, "AI 工作流运行失败");
                                    JsonNode output = value.path("outputs");
                                    String answer = output.isTextual() && !output.textValue().isBlank()
                                            ? output.textValue() : text.toString();
                                    if (answer.isBlank()) throw new ServiceException(502, "AI 工作流没有返回回答");
                                    return new Answer(answer, sources);
                                }
                                case "error", "workflow_failed" -> throw new ServiceException(502, "AI 工作流运行失败");
                                default -> { /* 节点入参、工具原始回执与凭据均不转发给浏览器。 */ }
                            }
                        }
                    }
                    throw new ServiceException(502, "AI 连接中断，回答未完成");
                });
    }

    private List<Source> sources(Scope s, JsonNode chunks) {
        var result = new ArrayList<Source>();
        for (JsonNode chunk : chunks) {
            if (!s.binding().getDatasetId().equals(chunk.path("dataset_id").asText(chunk.path("kb_id").asText()))) continue;
            JsonNode page = chunk.path("positions").path(0).path(0);
            String excerpt = chunk.path("content").asText("");
            result.add(new Source(chunk.path("document_id").asText(chunk.path("doc_id").asText()),
                    chunk.path("document_name").asText(chunk.path("docnm_kwd").asText(chunk.path("document_keyword").asText())),
                    page.isIntegralNumber() && page.asInt() > 0 ? page.asInt() : null,
                    excerpt.substring(0, Math.min(900, excerpt.length()))));
        }
        return result;
    }

    public Documents documents(Scope s, int page, int size) {
        JsonNode result = data(http.get().uri("/datasets/{kb}/documents?page={page}&page_size={size}",
                s.binding().getDatasetId(), page, size).headers(h -> h.addAll(auth(s))));
        var items = new ArrayList<Document>();
        for (JsonNode item : result.path("docs")) items.add(document(item));
        return new Documents(result.path("total").asLong(), items);
    }

    public Document upload(Scope s, MultipartFile file) throws IOException {
        String original = file.getOriginalFilename();
        String filename = original == null ? null :
                org.springframework.util.StringUtils.getFilename(original.replace('\\', '/'));
        if (file.isEmpty() || filename == null || filename.isBlank() || filename.chars().anyMatch(Character::isISOControl))
            throw new ServiceException(400, "请选择有效文件");
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("file", new ByteArrayResource(file.getBytes()) {
            @Override public String getFilename() { return filename; }
        });
        JsonNode result = data(post(s, "/datasets/" + s.binding().getDatasetId() + "/documents")
                .contentType(MediaType.MULTIPART_FORM_DATA).body(form));
        if (!result.path(0).hasNonNull("id")) throw new ServiceException(502, "AI 服务未返回文件编号");
        return document(result.get(0));
    }

    private Document document(JsonNode n) {
        return new Document(n.path("id").asText(), n.path("name").asText(), n.path("progress").asDouble(),
                n.path("chunk_count").asInt());
    }

    private void requireDocument(Scope s, String id) {
        JsonNode result = data(http.get().uri("/datasets/{kb}/documents?id={id}&page_size=1",
                s.binding().getDatasetId(), id).headers(h -> h.addAll(auth(s))), true);
        for (JsonNode document : result.path("docs")) if (id.equals(document.path("id").asText())) return;
        throw new ServiceException(404, "文件不存在或未获授权");
    }

    public void parse(Scope s, String id) {
        requireDocument(s, id);
        data(post(s, "/datasets/" + s.binding().getDatasetId() + "/chunks")
                .contentType(MediaType.APPLICATION_JSON).body(Map.of("document_ids", List.of(id))));
    }

    public void download(Scope s, String id, HttpServletResponse response) {
        requireDocument(s, id);
        http.get().uri("/datasets/{kb}/documents/{id}", s.binding().getDatasetId(), id)
                .headers(h -> h.addAll(auth(s))).exchange((request, upstream) -> {
                    MediaType type = upstream.getHeaders().getContentType();
                    // 错误也可能返回 HTTP 200 + JSON。下载前已按当前库查到文件元信息。
                    if (!upstream.getStatusCode().is2xxSuccessful() ||
                            (type != null && MediaType.APPLICATION_JSON.isCompatibleWith(type)
                                    && upstream.getHeaders().getContentDisposition().getFilename() == null))
                        throw new ServiceException(404, "文件不存在或无法读取");
                    String name = upstream.getHeaders().getContentDisposition().getFilename();
                    response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
                    response.setHeader("X-Content-Type-Options", "nosniff");
                    response.setHeader("Cache-Control", "no-store");
                    response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(name == null ? id : name, StandardCharsets.UTF_8).build().toString());
                    upstream.getBody().transferTo(response.getOutputStream());
                    return null;
                });
    }
}
