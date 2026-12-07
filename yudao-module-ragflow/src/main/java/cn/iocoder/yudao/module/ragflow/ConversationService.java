package cn.iocoder.yudao.module.ragflow;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DuplicateKeyException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static cn.iocoder.yudao.module.ragflow.RagflowProperties.Scope;

@Service
public class ConversationService {
    private static final Logger LOG = LoggerFactory.getLogger(ConversationService.class);
    public record Session(String id, String title, String assistant) {}
    public record Turn(String id, String question, String answer, String status, List<RagflowClient.Source> sources) {}
    private record Row(Session session, String agent, String dataset, String remote, String active, Timestamp expires) {}
    private record Run(Row session, Turn replay) {}

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final RagflowClient engine;
    private final ObjectMapper json;
    private static final String SESSION_FIELDS =
            "SELECT id,title,assistant,agent_id,dataset_id,remote_id,active_turn,lease_until FROM ragflow_session ";
    private static final String OWNER = "WHERE id=? AND tenant_id=? AND user_id=?";
    private static final RowMapper<Row> ROW = (rs, n) -> new Row(
            new Session(rs.getString("id"), rs.getString("title"), rs.getString("assistant")),
            rs.getString("agent_id"), rs.getString("dataset_id"), rs.getString("remote_id"),
            rs.getString("active_turn"), rs.getTimestamp("lease_until"));
    private static final TypeReference<List<RagflowClient.Source>> SOURCE_LIST = new TypeReference<>() {};

    public ConversationService(JdbcTemplate db, TransactionTemplate tx, RagflowClient engine, ObjectMapper json) {
        this.db = db; this.tx = tx; this.engine = engine; this.json = json;
    }

    public List<Session> sessions(Scope s) {
        return db.query(SESSION_FIELDS + "WHERE tenant_id=? AND user_id=? ORDER BY updated_at DESC,id DESC LIMIT 60",
                ROW, s.tenantId(), s.userId()).stream().filter(r -> bound(s, r)).map(Row::session).toList();
    }

    public Session create(Scope s, UUID id, String assistant, String title) {
        var agent = s.assistant(assistant);
        try {
            db.update("INSERT INTO ragflow_session (id,tenant_id,user_id,title,assistant,agent_id,dataset_id) VALUES (?,?,?,?,?,?,?)",
                    id.toString(), s.tenantId(), s.userId(), title, assistant, agent.agentId(), s.binding().getDatasetId());
        } catch (DuplicateKeyException ignored) {
            Session old = owned(s, id, false).session();
            if (!old.assistant().equals(assistant) || !old.title().equals(title))
                throw new ServiceException(409, "会话请求编号已被使用");
            return old;
        }
        return new Session(id.toString(), title, assistant);
    }

    private boolean bound(Scope s, Row row) {
        var configured = s.assistants().get(row.session().assistant());
        return configured != null && configured.agentId().equals(row.agent()) && s.binding().getDatasetId().equals(row.dataset());
    }

    private Row owned(Scope s, UUID id, boolean lock) {
        var rows = db.query(SESSION_FIELDS + OWNER + (lock ? " FOR UPDATE" : ""), ROW,
                id.toString(), s.tenantId(), s.userId());
        if (rows.isEmpty() || !bound(s, rows.get(0))) throw new ServiceException(404, "会话不存在或未获授权");
        return rows.get(0);
    }

    private Turn turn(java.sql.ResultSet rs, int ignored) throws java.sql.SQLException {
        try {
            return new Turn(rs.getString("id"), rs.getString("question"), rs.getString("answer"),
                    rs.getString("status"), json.readValue(rs.getString("sources"), SOURCE_LIST));
        } catch (IOException e) {
            throw new java.sql.SQLException("无法读取会话引用", e);
        }
    }

    void requireSessionOwner(Scope scope, UUID session) {
        owned(scope,session,false);
    }

    String completedAnswer(Scope scope, UUID session, UUID turnId) {
        owned(scope, session, false);
        var turns = db.query("SELECT status,answer FROM ragflow_turn WHERE session_id=? AND id=?",
                (rs,n) -> {
                    if (!"done".equals(rs.getString("status"))) throw new ServiceException(409, "请在回答完成后导出");
                    return rs.getString("answer");
                }, session.toString(), turnId.toString());
        if (turns.isEmpty()) throw new ServiceException(404, "回答不存在或未获授权");
        return turns.get(0);
    }

    public List<Turn> history(Scope s, UUID session) {
        if (expired(owned(s, session, false))) {
            tx.executeWithoutResult(transaction -> clearExpired(session, owned(s, session, true)));
        }
        return db.query("SELECT id,question,answer,status,sources FROM ragflow_turn WHERE session_id=? ORDER BY created_at,id",
                this::turn, session.toString());
    }

    private boolean expired(Row row) {
        return row.active() != null && row.expires() != null && !row.expires().toInstant().isAfter(Instant.now());
    }

    /** Called with the session row locked, only after its previous worker's lease has elapsed. */
    private boolean clearExpired(UUID session, Row row) {
        if (!expired(row)) return false;
        db.update("UPDATE ragflow_turn SET status='failed' WHERE session_id=? AND id=? AND status='running'",
                session.toString(), row.active());
        db.update("UPDATE ragflow_session SET active_turn=NULL,lease_until=NULL WHERE id=? AND active_turn=?",
                session.toString(), row.active());
        return true;
    }

    private Run reserve(Scope s, UUID session, UUID request, String question) {
        return tx.execute(transaction -> {
            Row row = owned(s, session, true);
            boolean leaseExpired = clearExpired(session, row);
            var previous = db.query("SELECT id,question,answer,status,sources FROM ragflow_turn WHERE session_id=? AND id=?",
                    this::turn, session.toString(), request.toString());
            if (!previous.isEmpty()) {
                Turn t = previous.get(0);
                if (!question.equals(t.question())) throw new ServiceException(409, "消息请求编号已被使用");
                if (!"running".equals(t.status())) return new Run(row, t);
                throw new ServiceException(409, "该消息已受理，请刷新会话查看结果");
            }
            Instant now = Instant.now();
            if (row.active() != null && !leaseExpired)
                throw new ServiceException(409, "请等待上一条回答完成");
            db.update("INSERT INTO ragflow_turn (session_id,id,question,answer,status,sources) VALUES (?,?,?,'','running','[]')",
                    session.toString(), request.toString(), question);
            // 超过引擎最长运行时间和一次网络读取超时后，允许接管异常退出的进程。
            db.update("UPDATE ragflow_session SET active_turn=?,lease_until=?,updated_at=CURRENT_TIMESTAMP(3) WHERE id=?",
                    request.toString(), Timestamp.from(now.plus(Duration.ofMinutes(6))), session.toString());
            return new Run(row, null);
        });
    }

    private void finish(UUID session, UUID request, String status, String answer, List<RagflowClient.Source> sources) {
        final String serialized;
        try { serialized = json.writeValueAsString(sources); }
        catch (IOException e) { throw new IllegalStateException(e); }
        tx.executeWithoutResult(transaction -> {
            int changed = db.update("UPDATE ragflow_session SET active_turn=NULL,lease_until=NULL,updated_at=CURRENT_TIMESTAMP(3) "
                    + "WHERE id=? AND active_turn=?", session.toString(), request.toString());
            if (changed != 1) throw new ServiceException(409, "会话已由其他请求接管");
            db.update("UPDATE ragflow_turn SET status=?,answer=?,sources=? WHERE session_id=? AND id=?",
                    status, answer, serialized, session.toString(), request.toString());
        });
    }

    public void stream(Scope s, UUID session, UUID request, String question, HttpServletResponse response) throws IOException {
        Run run = reserve(s, session, request, question);
        response.setContentType("text/event-stream;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        if (run.replay() != null) {
            if ("done".equals(run.replay().status())) emit(response, "done", run.replay());
            else emit(response, "failure", Map.of("message", "上次回答未完成，请重新提问"));
            return;
        }
        var partial = new StringBuilder();
        RagflowClient.Answer result;
        try {
            emit(response, "started", Map.of("id", request));
            String remote = run.session().remote();
            if (remote == null) {
                remote = engine.newSession(s, run.session().agent());
                int changed = db.update("UPDATE ragflow_session SET remote_id=? WHERE id=? AND active_turn=?",
                        remote, session.toString(), request.toString());
                if (changed != 1) throw new ServiceException(409, "会话状态已改变");
            }
            result = engine.run(s, run.session().agent(), remote, question, delta -> {
                partial.append(delta);
                emit(response, "delta", Map.of("text", delta));
            });
            finish(session, request, "done", result.text(), result.sources());
        } catch (Exception e) {
            // 不在应用日志中保存用户问题、上游响应或服务凭据。
            LOG.warn("RAGFlow turn {} ended before completion ({})", request, e.getClass().getSimpleName());
            finish(session, request, "failed", partial.toString(), List.of());
            emit(response, "failure", Map.of("message", "本次回答未完成，可刷新记录或重新提问"));
            return;
        }
        emit(response, "done", new Turn(request.toString(), question, result.text(), "done", result.sources()));
    }

    private void emit(HttpServletResponse response, String event, Object value) throws IOException {
        String frame = "event: " + event + "\ndata: " + json.writeValueAsString(value) + "\n\n";
        response.getOutputStream().write(frame.getBytes(StandardCharsets.UTF_8));
        response.flushBuffer();
    }
}
