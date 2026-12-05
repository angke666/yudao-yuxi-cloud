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
            db.update("""
                    INSERT INTO ai_platform_usage
                    (tenant_id,owner_id,app,engine_app,workflow_run_id,engine_run_id,operation_id,
                     input_tokens,output_tokens,total_tokens,price_version,test_amount)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE operation_id=operation_id
                    """, employee.tenant(), employee.employee(), app, run.release().engineApp(), run.id(), op.engineRunId(),
                    op.operationId(), op.input(), op.output(), op.total(),
                    run.release().testPricing() ? PRICE_VERSION : null,
                    run.release().testPricing() ? op.amount() : null);
        }
        db.update("DELETE FROM ai_platform_usage_sync WHERE run_id=?", run.id());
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
