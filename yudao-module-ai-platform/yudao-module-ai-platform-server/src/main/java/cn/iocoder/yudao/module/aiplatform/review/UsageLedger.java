package cn.iocoder.yudao.module.aiplatform.review;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.security.EmployeePrincipal;
import cn.iocoder.yudao.module.aiplatform.workflow.WorkflowStore.Run;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Component
public class UsageLedger {
    private static final String PRICE_VERSION = "test-cny-v1";
    private static final BigDecimal PRICE_PER_TOKEN = new BigDecimal("0.00001000");
    private final JdbcTemplate db;

    public UsageLedger(JdbcTemplate db) {
        this.db = db;
    }

    public record Operation(String engineRunId, String operationId, Long input, Long output, Long total) {
        public static Operation from(JsonNode row) {
            var usage = row.path("usage");
            return new Operation(identifier(row, "run_id", 64), identifier(row, "operation_id", 128),
                    tokens(usage, "input_tokens"), tokens(usage, "output_tokens"), tokens(usage, "total_tokens"));
        }

        private static String identifier(JsonNode row, String field, int limit) {
            String value = row.path(field).asText("");
            if (value.isBlank() || value.length() > limit)
                throw new ServiceException(502, "引擎用量回执缺少调用标识");
            return value;
        }

        private static Long tokens(JsonNode usage, String field) {
            var value = usage.path(field);
            return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() >= 0
                    ? value.asLong() : null;
        }

        BigDecimal amount() {
            return total == null || input == null || output == null
                    ? null : PRICE_PER_TOKEN.multiply(BigDecimal.valueOf(total));
        }
    }

    @Transactional
    public void record(EmployeePrincipal employee, String app, Run run,
                       List<Operation> operations) {
        for (var op : operations) {
            recordOperation(employee, app, run.release().engineApp(), run.id(), run.release().testPricing(), op);
        }
        db.update("DELETE FROM ai_platform_usage_sync WHERE run_id=?", run.id());
    }

    @Transactional
    public void recordManagedOperation(EmployeePrincipal employee, String app, String engineApp, String correlation,
                                       String thread, String agent, boolean testPricing, Operation op) {
        db.update("""
                INSERT INTO ai_platform_usage_source(tenant_id,engine_app,engine_run_id,thread_id,agent)
                VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE engine_run_id=engine_run_id
                """, employee.tenant(), engineApp, op.engineRunId(), thread, agent);
        recordOperation(employee, app, engineApp, correlation, testPricing, op);
    }

    private void recordOperation(EmployeePrincipal employee, String app, String engineApp, String correlation,
                                boolean testPricing, Operation op) {
        db.update("""
                INSERT INTO ai_platform_usage
                (tenant_id,owner_id,app,engine_app,workflow_run_id,engine_run_id,operation_id,
                 input_tokens,output_tokens,total_tokens,price_version,test_amount)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE
                 test_amount=COALESCE(test_amount,IF(price_version=?, ?, NULL)),
                 input_tokens=COALESCE(input_tokens,VALUES(input_tokens)),
                 output_tokens=COALESCE(output_tokens,VALUES(output_tokens)),
                 total_tokens=COALESCE(total_tokens,VALUES(total_tokens))
                """, employee.tenant(), employee.employee(), app, engineApp, correlation, op.engineRunId(),
                op.operationId(), op.input(), op.output(), op.total(),
                testPricing ? PRICE_VERSION : null,
                testPricing ? op.amount() : null, PRICE_VERSION, op.amount());
    }

    public record PersonalEntry(String app, String engineRunId, String operationId, String sessionId, String agent,
                                Long totalTokens, String priceVersion, String testAmount) {}

    public List<PersonalEntry> personal(EmployeePrincipal employee, int offset) {
        return db.query("""
                SELECT u.app,u.engine_run_id,u.operation_id,u.total_tokens,u.price_version,u.test_amount,
                       COALESCE(s.thread_id,w.session_id),COALESCE(s.agent,v.agent)
                FROM ai_platform_usage u LEFT JOIN ai_platform_usage_source s
                  ON s.tenant_id=u.tenant_id AND s.engine_app=u.engine_app AND s.engine_run_id=u.engine_run_id
                LEFT JOIN ai_platform_run w ON w.id=u.workflow_run_id COLLATE utf8mb4_bin AND w.tenant_id=u.tenant_id
                  AND w.app='contract-review' AND u.app='contract-review'
                LEFT JOIN ai_platform_release v ON v.tenant_id=w.tenant_id AND v.app=w.app AND v.version=w.version
                WHERE u.tenant_id=? AND u.owner_id=? ORDER BY u.app,u.engine_app,u.engine_run_id,u.operation_id LIMIT 100 OFFSET ?
                """, (row, n) -> {
            var amount = row.getBigDecimal(6);
            return new PersonalEntry(row.getString(1), row.getString(2), row.getString(3), row.getString(7), row.getString(8),
                    row.getObject(4, Long.class), row.getString(5), amount == null ? null : amount.toPlainString());
        }, employee.tenant(), employee.employee(), offset);
    }

    public record Entry(String engineRunId, String operationId, Long inputTokens, Long outputTokens,
                        Long totalTokens, String currency, String priceVersion, String testAmount) {}

    public List<Entry> list(EmployeePrincipal employee, String app, String runId) {
        return db.query("""
                SELECT engine_run_id,operation_id,input_tokens,output_tokens,total_tokens,price_version,test_amount
                FROM ai_platform_usage
                WHERE tenant_id=? AND owner_id=? AND app=? AND workflow_run_id=?
                ORDER BY engine_run_id, operation_id
                """, (row, index) -> {
            var amount = row.getBigDecimal("test_amount");
            return new Entry(row.getString("engine_run_id"), row.getString("operation_id"),
                    row.getObject("input_tokens", Long.class), row.getObject("output_tokens", Long.class),
                    row.getObject("total_tokens", Long.class),
                    row.getString("price_version") == null ? null : "CNY", row.getString("price_version"),
                    amount == null ? null : amount.toPlainString());
        }, employee.tenant(), employee.employee(), app, runId);
    }
}
