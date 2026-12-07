package cn.iocoder.yudao.module.ragflow;

import static cn.iocoder.yudao.module.ragflow.RagflowProperties.*;

import cn.iocoder.yudao.framework.common.exception.ServiceException;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class WorkflowStudio {
    public record Card(
            String code,
            String name,
            String description,
            long revision,
            long publishedRevision,
            Long testedRevision,
            String updatedAt) {}

    public record Tool(String code, String name) {}

    public record Detail(
            Card workflow,
            StudioGraph.Graph graph,
            List<RagflowClient.Model> models,
            List<Tool> tools) {}

    public record Trial(
            String answer,
            List<RagflowClient.Source> sources,
            List<RagflowClient.Step> steps,
            long revision) {}

    public record Catalog(String code, String name, String remark) {}

    private record Saved(
            Card card, String remote, boolean fromConfig, String signature, JsonNode dsl) {}

    private static final Logger LOG = LoggerFactory.getLogger(WorkflowStudio.class);
    private static final String SELECT =
            "SELECT * FROM ragflow_workflow WHERE tenant_id=? AND dataset_id=? ";
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final RagflowClient engine;
    private final RagflowProperties properties;
    private final StudioGraph graphs;
    private final OfficialCanvas official;
    private final ObjectMapper json;

    public WorkflowStudio(
            JdbcTemplate db,
            TransactionTemplate tx,
            RagflowClient engine,
            RagflowProperties properties,
            StudioGraph graphs,
            OfficialCanvas official,
            ObjectMapper json) {
        this.db = db;
        this.tx = tx;
        this.engine = engine;
        this.properties = properties;
        this.graphs = graphs;
        this.official = official;
        this.json = json;
    }

    public Scope scope() {
        Scope s = properties.currentScope();
        importConfigured(s);
        var assistants = new LinkedHashMap<String, Assistant>();
        db.query(
                "SELECT code,live_name,remote_id,from_config FROM ragflow_workflow WHERE"
                    + " tenant_id=? AND dataset_id=? AND published_revision>0 ORDER BY from_config"
                    + " DESC,code",
                rs -> {
                    String code = rs.getString("code"), remote = rs.getString("remote_id");
                    if (matchesBinding(s, code, remote, rs.getBoolean("from_config")))
                        assistants.put(code, new Assistant(rs.getString("live_name"), remote));
                },
                s.tenantId(),
                s.binding().getDatasetId());
        return new Scope(
                s.tenantId(), s.userId(), s.binding(), Collections.unmodifiableMap(assistants));
    }

    private boolean matchesBinding(Scope s, String code, String remote, boolean fromConfig) {
        Assistant configured = s.binding().getAssistants().get(code);
        return fromConfig
                ? configured != null && Objects.equals(configured.agentId(), remote)
                : configured == null;
    }

    public List<Catalog> published(Scope s) {
        var result = new LinkedHashMap<String, Catalog>();
        s.assistants().forEach((code, a) -> result.put(code, new Catalog(code, a.name(), "")));
        db.query(
                "SELECT code,live_name,live_description,remote_id,from_config FROM ragflow_workflow"
                        + " WHERE tenant_id=? AND dataset_id=? AND published_revision>0",
                rs -> {
                    String code = rs.getString("code");
                    if (matchesBinding(
                            s, code, rs.getString("remote_id"), rs.getBoolean("from_config")))
                        result.put(
                                code,
                                new Catalog(
                                        code,
                                        rs.getString("live_name"),
                                        rs.getString("live_description")));
                },
                s.tenantId(),
                s.binding().getDatasetId());
        return List.copyOf(result.values());
    }

    private Card card(ResultSet rs) throws SQLException {
        return new Card(
                rs.getString("code"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getLong("revision"),
                rs.getLong("published_revision"),
                rs.getObject("tested_revision", Long.class),
                rs.getString("updated_at"));
    }

    private Saved decode(ResultSet rs, int ignored) throws SQLException {
        try {
            return new Saved(
                    card(rs),
                    rs.getString("remote_id"),
                    rs.getBoolean("from_config"),
                    rs.getString("remote_signature"),
                    json.readTree(rs.getString("draft_dsl")));
        } catch (java.io.IOException ex) {
            throw new SQLException("工作流草稿无法读取", ex);
        }
    }

    private void importConfigured(Scope s) {
        Set<String> known =
                new HashSet<>(
                        db.queryForList(
                                "SELECT code FROM ragflow_workflow WHERE tenant_id=?",
                                String.class,
                                s.tenantId()));
        for (var e : s.binding().getAssistants().entrySet()) {
            if (known.contains(e.getKey())) continue;
            JsonNode upstream = engine.workflow(s, e.getValue().agentId());
            String desc = upstream.path("description").asText("");
            // 保存原始 DSL 在服务端，编辑接口只投影可公开的字段。
            try {
                db.update(
                        "INSERT INTO ragflow_workflow"
                            + " (tenant_id,code,dataset_id,name,description,draft_dsl,revision,published_revision,remote_id,from_config,remote_signature,live_name,live_description)"
                            + " VALUES(?,?,?,?,?,?,1,?,?,1,?,?,?)",
                        s.tenantId(),
                        e.getKey(),
                        s.binding().getDatasetId(),
                        e.getValue().name(),
                        desc,
                        upstream.path("dsl").toString(),
                        upstream.path("release").asBoolean() ? 1 : 0,
                        e.getValue().agentId(),
                        signature(upstream),
                        e.getValue().name(),
                        desc);
            } catch (DuplicateKeyException ignored) {
                /* 另一台实例已同时导入同一条已配置记录。 */
            }
        }
    }

    private String signature(JsonNode remote) {
        try {
            JsonNode dsl = remote.path("dsl");
            byte[] input =
                    json.writeValueAsBytes(
                            List.of(
                                    remote.path("title").asText(""),
                                    remote.path("description").asText(""),
                                    dsl.path("components"),
                                    dsl.path("graph")));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Saved get(Scope s, String code, boolean locked) {
        var values =
                db.query(
                        SELECT + "AND code=?" + (locked ? " FOR UPDATE" : ""),
                        this::decode,
                        s.tenantId(),
                        s.binding().getDatasetId(),
                        code);
        if (values.isEmpty()
                || !matchesBinding(s, code, values.get(0).remote(), values.get(0).fromConfig()))
            throw new ServiceException(404, "工作流不存在或未获授权");
        return values.get(0);
    }

    public List<Card> list(Scope s) {
        var cards = new ArrayList<Card>();
        db.query(
                "SELECT"
                    + " code,name,description,revision,published_revision,tested_revision,updated_at,remote_id,from_config"
                    + " FROM ragflow_workflow WHERE tenant_id=? AND dataset_id=? ORDER BY"
                    + " updated_at DESC,code",
                rs -> {
                    if (matchesBinding(
                            s,
                            rs.getString("code"),
                            rs.getString("remote_id"),
                            rs.getBoolean("from_config"))) cards.add(card(rs));
                },
                s.tenantId(),
                s.binding().getDatasetId());
        return cards;
    }

    public Detail detail(Scope s, String code) {
        Saved w = get(s, code, false);
        return new Detail(
                w.card(),
                graphs.read(w.dsl(), s),
                chatModels(s),
                s.binding().getTools().entrySet().stream()
                        .map(e -> new Tool(e.getKey(), e.getValue().name()))
                        .toList());
    }

    private List<RagflowClient.Model> chatModels(Scope s) {
        return engine.models(s).stream().filter(m -> m.types().contains("chat")).toList();
    }

    private Set<String> modelIds(Scope s) {
        return chatModels(s).stream().map(RagflowClient.Model::id).collect(Collectors.toSet());
    }

    public record CanvasView(Card workflow, ObjectNode dsl, ObjectNode resources) {}

    public CanvasView officialCanvas(Scope scope, String code) {
        Saved w = get(scope, code, false);
        return new CanvasView(
                w.card(),
                official.view(w.dsl(), scope, modelIds(scope)),
                engine.editorResources(scope, official.permittedMemories(w.dsl(), scope)));
    }

    public CanvasView saveOfficial(Scope scope, String code, long revision, JsonNode dsl) {
        Saved w = get(scope, code, false);
        revision(w, revision);
        ObjectNode stored = official.save(dsl, w.dsl(), scope, modelIds(scope));
        int rows =
                db.update(
                        "UPDATE ragflow_workflow SET"
                            + " draft_dsl=?,revision=revision+1,tested_revision=NULL,"
                            + " updated_at=CURRENT_TIMESTAMP(3) WHERE tenant_id=? AND dataset_id=?"
                            + " AND code=? AND revision=?",
                        stored.toString(),
                        scope.tenantId(),
                        scope.binding().getDatasetId(),
                        code,
                        revision);
        if (rows != 1) throw new ServiceException(409, "草稿已变更，请重新载入");
        return officialCanvas(scope, code);
    }

    private ObjectNode executable(Saved draft, Scope scope, List<RagflowClient.Model> available) {
        if (official.authored(draft.dsl())) {
            return official.execute(
                    draft.dsl(),
                    scope,
                    available.stream().map(RagflowClient.Model::id).collect(Collectors.toSet()));
        }
        StudioGraph.Graph graph = graphs.read(draft.dsl(), scope);
        for (StudioGraph.Node node : graph.nodes()) {
            if ("Agent".equals(node.kind()) && node.fields().path("model").asText("").isBlank()) {
                String tenantDefault =
                        available.stream()
                                .filter(RagflowClient.Model::selected)
                                .map(RagflowClient.Model::id)
                                .findFirst()
                                .orElseThrow(
                                        () -> new ServiceException(400, "请先配置租户默认对话模型，或在节点中指定模型"));
                node.fields().put("model", tenantDefault);
            }
        }
        Set<String> ids =
                available.stream().map(RagflowClient.Model::id).collect(Collectors.toSet());
        return graphs.compile(draft.dsl(), graph, scope, ids, true);
    }

    public Detail create(Scope s, String code, String name, String description, String template) {
        if (s.binding().getAssistants().containsKey(code))
            throw new ServiceException(409, "工作流标识已存在");
        JsonNode dsl = graphs.compile(null, graphs.initial(template), s, Set.of(), false);
        try {
            db.update(
                    "INSERT INTO ragflow_workflow"
                            + " (tenant_id,code,dataset_id,name,description,draft_dsl)"
                            + " VALUES(?,?,?,?,?,?)",
                    s.tenantId(),
                    code,
                    s.binding().getDatasetId(),
                    name.strip(),
                    description,
                    dsl.toString());
        } catch (DuplicateKeyException ex) {
            throw new ServiceException(409, "工作流标识已存在");
        }
        return detail(s, code);
    }

    private void revision(Saved w, long revision) {
        if (w.card().revision() != revision) throw new ServiceException(409, "草稿已被其他人更新，请重新载入后编辑");
    }

    public Detail save(
            Scope s,
            String code,
            long revision,
            String name,
            String description,
            StudioGraph.Graph graph) {
        Saved w = get(s, code, false);
        revision(w, revision);
        JsonNode dsl = graphs.compile(w.dsl(), graph, s, modelIds(s), false);
        int rows =
                db.update(
                        "UPDATE ragflow_workflow SET"
                            + " name=?,description=?,draft_dsl=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP(3)"
                            + " WHERE tenant_id=? AND code=? AND dataset_id=? AND revision=?",
                        name.strip(),
                        description,
                        dsl.toString(),
                        s.tenantId(),
                        code,
                        s.binding().getDatasetId(),
                        revision);
        if (rows != 1) throw new ServiceException(409, "草稿已变更，请重新载入");
        return detail(s, code);
    }

    public JsonNode componentPreview(
            Scope s,
            String code,
            long revision,
            JsonNode canvas,
            String componentId,
            boolean formOnly,
            JsonNode arguments) {
        Saved existing = get(s, code, false);
        revision(existing, revision);
        Set<String> models = modelIds(s);
        JsonNode stored = official.save(canvas, existing.dsl(), s, models);
        JsonNode live = official.execute(stored, s, models);
        JsonNode component = live.path("components").path(componentId);
        if (component.isMissingNode()) throw new ServiceException(404, "节点不属于当前工作流");
        JsonNode config = component.path("obj").path("params");
        String kind = component.path("obj").path("component_name").asText();
        if (!formOnly
                && ("Invoke".equals(kind)
                        || "Retrieval".equals(kind)
                        || !config.path("memory_ids").isEmpty()
                        || !config.path("tools").isEmpty()
                        || !config.path("mcp").isEmpty())) {
            throw new ServiceException(400, "此节点使用租户资源，请通过工作流试运行传入已授权的业务身份");
        }
        if (arguments != null && (!arguments.isObject() || arguments.toString().length() > 64000))
            throw new ServiceException(400, "节点测试入参格式不正确");
        String preview = engine.createWorkflow(s, "节点试跑-" + UUID.randomUUID(), "", live);
        try {
            return engine.componentPreview(s, preview, componentId, formOnly, arguments);
        } finally {
            try {
                engine.discardPreview(s, preview);
            } catch (RuntimeException failure) {
                LOG.warn("Could not remove component preview {}", preview);
            }
        }
    }

    public Trial test(Scope s, String code, long revision, String question) {
        Saved w = get(s, code, false);
        revision(w, revision);
        JsonNode dsl = executable(w, s, chatModels(s));
        String preview =
                engine.createWorkflow(s, "试跑-" + UUID.randomUUID(), w.card().description(), dsl);
        String subject = s.subject() + ":preview:" + code;
        try {
            String sid = engine.newSession(s, preview, subject);
            List<RagflowClient.Step> steps = new ArrayList<>();
            var answer = engine.run(s, preview, sid, question, subject, delta -> {}, steps::add);
            db.update(
                    "UPDATE ragflow_workflow SET tested_revision=? WHERE tenant_id=? AND code=? AND"
                            + " revision=?",
                    revision,
                    s.tenantId(),
                    code,
                    revision);
            return new Trial(answer.text(), answer.sources(), steps, revision);
        } finally {
            try {
                engine.discardPreview(s, preview);
            } catch (RuntimeException ex) {
                LOG.warn("Could not remove temporary workflow {} after preview", preview);
            }
        }
    }

    public Detail importEngineVersion(Scope s, String code, long revision) {
        tx.executeWithoutResult(
                t -> {
                    Saved w = get(s, code, true);
                    revision(w, revision);
                    if (w.remote() == null) throw new ServiceException(400, "此草稿还没有对应的引擎版本");
                    JsonNode engineVersion = engine.workflow(s, w.remote());
                    String name = engineVersion.path("title").asText(w.card().name());
                    String suffix = " [" + code + "]";
                    if (name.endsWith(suffix))
                        name = name.substring(0, name.length() - suffix.length());
                    String description = engineVersion.path("description").asText("");
                    boolean released = engineVersion.path("release").asBoolean();
                    db.update(
                            "UPDATE ragflow_workflow SET"
                                + " name=?,description=?,draft_dsl=?,revision=?,tested_revision=NULL,remote_signature=?,"
                                + "published_revision=IF(?,?,published_revision),live_name=IF(?,?,live_name),live_description=IF(?,?,live_description),updated_at=CURRENT_TIMESTAMP(3)"
                                + " WHERE tenant_id=? AND code=?",
                            name,
                            description,
                            engineVersion.path("dsl").toString(),
                            revision + 1,
                            signature(engineVersion),
                            released,
                            revision + 1,
                            released,
                            name,
                            released,
                            description,
                            s.tenantId(),
                            code);
                });
        return detail(s, code);
    }

    public Detail publish(Scope s, String code, long revision) {
        List<RagflowClient.Model> models = chatModels(s);
        // 先持久化预留的、不向员工展示的引擎 ID。随后的发布可安全重试。
        tx.executeWithoutResult(
                t -> {
                    Saved w = get(s, code, true);
                    revision(w, revision);
                    if (w.remote() != null) return;
                    JsonNode dsl = executable(w, s, models);
                    String remote =
                            engine.createWorkflow(s, engineTitle(w), w.card().description(), dsl);
                    org.springframework.transaction.support.TransactionSynchronizationManager
                            .registerSynchronization(
                                    new org.springframework.transaction.support
                                            .TransactionSynchronization() {
                                        @Override
                                        public void afterCompletion(int status) {
                                            if (status != STATUS_ROLLED_BACK) return;
                                            try {
                                                engine.discardPreview(s, remote);
                                            } catch (RuntimeException ex) {
                                                LOG.warn(
                                                        "Could not remove the unused publication"
                                                                + " target {}",
                                                        remote);
                                            }
                                        }
                                    });
                    db.update(
                            "UPDATE ragflow_workflow SET remote_id=? WHERE tenant_id=? AND code=?",
                            remote,
                            s.tenantId(),
                            code);
                });
        tx.executeWithoutResult(
                t -> {
                    Saved w = get(s, code, true);
                    revision(w, revision);
                    if (w.card().publishedRevision() == revision) return;
                    ObjectNode dsl = executable(w, s, models);
                    JsonNode remote = engine.workflow(s, w.remote());
                    boolean same =
                            engineTitle(w).equals(remote.path("title").asText())
                                    && w.card()
                                            .description()
                                            .equals(remote.path("description").asText(""))
                                    && dsl.path("components")
                                            .equals(remote.path("dsl").path("components"))
                                    && dsl.path("graph").equals(remote.path("dsl").path("graph"));
                    if (w.signature() != null && !w.signature().equals(signature(remote)) && !same)
                        throw new ServiceException(409, "引擎中的流程已由其他入口修改，未覆盖对方版本");
                    if (!same || !remote.path("release").asBoolean()) {
                        engine.publishWorkflow(
                                s,
                                w.remote(),
                                engineTitle(w),
                                w.card().description(),
                                dsl,
                                revision);
                        remote = engine.workflow(s, w.remote());
                    }
                    db.update(
                            "UPDATE ragflow_workflow SET"
                                + " published_revision=?,live_name=name,live_description=description,remote_signature=?,updated_at=CURRENT_TIMESTAMP(3)"
                                + " WHERE tenant_id=? AND code=?",
                            revision,
                            signature(remote),
                            s.tenantId(),
                            code);
                });
        return detail(s, code);
    }

    private String engineTitle(Saved w) {
        // 多个业务流程可以使用同一个显示名称；RAGFlow 对同一账号的画布名要求唯一。
        return w.card().name() + " [" + w.card().code() + "]";
    }
}
