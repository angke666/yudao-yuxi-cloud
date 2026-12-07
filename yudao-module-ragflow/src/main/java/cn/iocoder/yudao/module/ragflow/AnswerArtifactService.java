package cn.iocoder.yudao.module.ragflow;

import static cn.iocoder.yudao.module.ragflow.RagflowProperties.Scope;

import cn.iocoder.yudao.framework.common.exception.ServiceException;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class AnswerArtifactService {
    public record Artifact(
            String id,
            String format,
            String filename,
            String status,
            Integer size,
            String sha256) {}

    public record Download(Artifact artifact, String mediaType, byte[] content) {}

    private record Stored(Artifact meta, UUID session) {}

    private static final String FIELDS =
            "SELECT id,session_id,turn_id,format,file_size,sha256, CASE WHEN status='rendering' AND"
                + " lease_until<=CURRENT_TIMESTAMP(3) THEN 'retryable' ELSE status END AS state"
                + " FROM eap_answer_artifact WHERE tenant_id=? AND owner_id=? ";
    private static final String LEASE = "TIMESTAMPADD(MINUTE,5,CURRENT_TIMESTAMP(3))";
    private static final RowMapper<Stored> ROW =
            (rs, n) -> {
                var format = AnswerDocument.Format.parse(rs.getString("format"));
                var turn = UUID.fromString(rs.getString("turn_id"));
                String filename =
                        "知识回答-" + turn.toString().substring(0, 8) + "." + format.extension;
                var meta =
                        new Artifact(
                                rs.getString("id"),
                                format.code,
                                filename,
                                rs.getString("state"),
                                rs.getObject("file_size", Integer.class),
                                rs.getString("sha256"));
                return new Stored(meta, UUID.fromString(rs.getString("session_id")));
            };

    private final JdbcTemplate db;
    private final ConversationService conversations;
    private final RagflowClient engine;

    public AnswerArtifactService(
            JdbcTemplate db, ConversationService conversations, RagflowClient engine) {
        this.db = db;
        this.conversations = conversations;
        this.engine = engine;
    }

    public Artifact create(Scope s, UUID session, UUID turn, String requestedFormat) {
        var format = AnswerDocument.Format.parse(requestedFormat);
        String answer = conversations.completedAnswer(s, session, turn);
        String id = UUID.randomUUID().toString();
        UUID claim = UUID.randomUUID();
        try {
            db.update(
                    "INSERT INTO"
                        + " eap_answer_artifact(id,tenant_id,owner_id,session_id,turn_id,format,status,claim_id,lease_until)"
                        + " VALUES(?,?,?,?,?,?,'rendering',?,"
                            + LEASE
                            + ")",
                    id,
                    s.tenantId(),
                    s.userId(),
                    session.toString(),
                    turn.toString(),
                    format.code,
                    claim.toString());
        } catch (DuplicateKeyException existing) {
            var rows =
                    db.query(
                            FIELDS + " AND session_id=? AND turn_id=? AND format=?",
                            ROW,
                            s.tenantId(),
                            s.userId(),
                            session.toString(),
                            turn.toString(),
                            format.code);
            if (rows.isEmpty()) throw missing();
            Artifact meta = rows.get(0).meta();
            if ("ready".equals(meta.status()) || "rendering".equals(meta.status())) return meta;
            id = meta.id();
            int reserved =
                    db.update(
                            "UPDATE eap_answer_artifact SET"
                                + " status='rendering',claim_id=?,lease_until="
                                    + LEASE
                                    + " WHERE id=? AND tenant_id=? AND owner_id=? AND"
                                    + " (status='failed' OR (status='rendering' AND"
                                    + " lease_until<=CURRENT_TIMESTAMP(3)))",
                            claim.toString(),
                            id,
                            s.tenantId(),
                            s.userId());
            if (reserved == 0) return metadata(s, UUID.fromString(id));
        }

        // No SQL lock or transaction spans the engine call. A finished turn has immutable content.
        try {
            byte[] bytes = engine.renderAnswerDocument(s, answer, format, claim);
            db.update(
                    "UPDATE eap_answer_artifact SET"
                        + " status='ready',content=?,file_size=?,sha256=?,claim_id=NULL,lease_until=NULL"
                        + " WHERE id=? AND tenant_id=? AND owner_id=? AND status='rendering' AND"
                        + " claim_id=?",
                    bytes,
                    bytes.length,
                    hash(bytes),
                    id,
                    s.tenantId(),
                    s.userId(),
                    claim.toString());
        } catch (RuntimeException failure) {
            int released =
                    db.update(
                            "UPDATE eap_answer_artifact SET"
                                + " status='failed',claim_id=NULL,lease_until=NULL WHERE id=? AND"
                                + " tenant_id=? AND owner_id=? AND status='rendering' AND"
                                + " claim_id=?",
                            id,
                            s.tenantId(),
                            s.userId(),
                            claim.toString());
            if (released == 1) throw failure;
        }
        return metadata(s, UUID.fromString(id));
    }

    public Artifact metadata(Scope s, UUID id) {
        var rows = db.query(FIELDS + " AND id=?", ROW, s.tenantId(), s.userId(), id.toString());
        if (rows.isEmpty()) throw missing();
        Stored row = rows.get(0);
        conversations.requireSessionOwner(s, row.session());
        return row.meta();
    }

    public Download download(Scope s, UUID id) {
        Artifact meta = metadata(s, id);
        if (!"ready".equals(meta.status())) throw new ServiceException(409, "文档尚未就绪，请重新查看导出状态");
        var blobs =
                db.query(
                        "SELECT content FROM eap_answer_artifact WHERE id=? AND tenant_id=? AND"
                            + " owner_id=? AND status='ready'",
                        (rs, n) -> rs.getBytes(1),
                        id.toString(),
                        s.tenantId(),
                        s.userId());
        if (blobs.isEmpty()) throw missing();
        return new Download(
                meta, AnswerDocument.Format.parse(meta.format()).mediaType, blobs.get(0));
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ServiceException missing() {
        return new ServiceException(404, "文档不存在或未获授权");
    }
}
