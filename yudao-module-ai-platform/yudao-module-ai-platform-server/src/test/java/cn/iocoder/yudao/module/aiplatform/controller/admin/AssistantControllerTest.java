package cn.iocoder.yudao.module.aiplatform.controller.admin;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import cn.iocoder.yudao.module.aiplatform.creation.YuxiSessions;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;

class AssistantControllerTest {
    private final ObjectMapper json = new ObjectMapper();
    private final WorkshopProperties.Tenant tenant = new WorkshopProperties.Tenant();
    private final WorkshopProperties.Actor actor = new WorkshopProperties.Actor(5, 7, tenant);
    private final WorkshopProperties settings = new WorkshopProperties() {
        @Override public Actor currentActor(String space) { return actor; }
    };
    private final UUID id = UUID.randomUUID();
    private final Map<String, JsonNode> reads = new HashMap<>();
    private final AssistantController controller;

    AssistantControllerTest() {
        tenant.setAssistants(Map.of("support", "support-v1"));
        settings.setBaseUrl(URI.create("http://localhost"));
        YuxiSessions engine = new YuxiSessions(settings, json) {
            @Override public JsonNode agentDirectory(WorkshopProperties.Actor who) {
                assertEquals(actor, who);
                return reads.get("directory");
            }
            @Override public void requireAgent(WorkshopProperties.Actor who, String slug) {
                assertEquals(actor, who);
                assertEquals("support-v1", slug);
            }
            @Override public JsonNode request(WorkshopProperties.Actor who, String method, String path, Object body, String intent) {
                assertEquals(actor, who);
                assertEquals("GET", method, "Unauthorized decisions must never reach the engine");
                return Objects.requireNonNull(reads.get(path));
            }
        };
        controller = new AssistantController(settings, engine, json, null);
    }

    @Test
    void catalogEntriesIntersectVisibleDefinitionsWithTenantAliases() throws Exception {
        tenant.setAssistants(Map.of("support", "support-v1", "retired", "gone"));
        reads.put("directory", json.readTree("""
                [{"id":"support-v1","name":"服务导航","description":"办事指南"},{"id":"other","name":"其他业务"}]
                """));
        assertEquals(List.of(new AssistantController.CatalogEntry("support", "服务导航", "办事指南")),
                controller.entries().getData());
    }

    @Test
    void correlatesByPublicDeclarationAndFiltersEachToolsResult() throws Exception {
        reads.put("/" + id, json.readTree("""
            {"agent":{"id":"support-v1"},"status":"completed"}
            """));
        tenant.setToolResultFields(Map.of("lookup", Set.of("ticket")));
        List<Map<String, Object>> items = new ArrayList<>();
        for (String name : List.of("internal", "lookup")) {
            items.add(Map.of("type", "function_call_output", "call_id", "reused", "status", "completed",
                    "yuxi", Map.of("call_item_id", name), "output",
                    json.writeValueAsString(Map.of("ticket", "lookup".equals(name) ? "T-7" : "private", "secret", "x"))));
            items.add(Map.of("type", "function_call", "id", name, "call_id", "reused", "name", name, "status", "completed"));
        }
        reads.put("/" + id + "/items?limit=100&order=desc", json.valueToTree(Map.of("data", items)));
        var cards = controller.history("support", id).getData().tools();
        assertEquals(2, cards.size());
        assertEquals(Map.of("ticket", "T-7"), cards.get(0).result());
        assertTrue(cards.get(1).result().isEmpty());
    }

    @Test
    void publishesOnlyConfiguredFieldsFromOneCompletedMcpTextBlock() throws Exception {
        tenant.setToolResultFields(Map.of("lookup", Set.of("ticket", "nested", "oversize")));
        String result = json.writeValueAsString(Map.of(
                "ticket", "T-7", "private", "hidden", "nested", Map.of("id", 8), "oversize", "x".repeat(2001)));
        var block = Map.of("type", "input_text", "text", result);
        assertEquals(Map.of("ticket", "T-7"), projectedResult(List.of(block), "completed"));
        assertEquals(Map.of("ticket", "T-7"), projectedResult(Map.of("ticket", "T-7"), "completed"));
        assertEquals(Map.of(), projectedResult(List.of(block), "failed"));
        assertEquals(Map.of(), projectedResult(List.of(Map.of("type", "input_text", "text", result + "{}")), "completed"));
        assertEquals(Map.of(), projectedResult(List.of(block, block), "completed"));
        assertEquals(Map.of(), projectedResult(List.of(Map.of("type", "input_image", "text", result)), "completed"));
        assertEquals(Map.of(), projectedResult(List.of(Map.of("type", "input_text", "text", "{broken")), "completed"));
        assertEquals(Map.of(), projectedResult(List.of(Map.of("type", "input_text", "text", result + " ".repeat(65536))), "completed"));
    }

    private Map<String, String> projectedResult(Object output, String status) throws Exception {
        reads.put("/" + id, json.readTree("""
                {"agent":{"id":"support-v1"},"status":"completed"}
                """));
        var items = List.of(
                Map.of("type", "function_call_output", "status", status,
                        "yuxi", Map.of("call_item_id", "decl-1"), "output", output),
                Map.of("type", "function_call", "id", "decl-1", "name", "lookup", "status", "completed"));
        reads.put("/" + id + "/items?limit=100&order=desc", json.valueToTree(Map.of("data", items)));
        return controller.history("support", id).getData().tools().get(0).result();
    }

    @Test
    void undisclosedArgumentsRejectForgedApprovalAndStaleWaitpoints() throws Exception {
        reads.put("/" + id, json.readTree("""
          {"agent":{"id":"support-v1"},"status":"requires_action","yuxi":{"current_turn":{"id":"t",
          "waitpoint":{"id":"w","kind":"approval","calls":[{"name":"send","call_id":"c","args":{"subject":"order","internal":"hidden"},
          "allowed_decisions":["approve","reject"]}]}}}}
          """));
        tenant.setToolReviewFields(Map.of("send", Set.of("subject")));
        var decision = List.of(new AssistantController.Decision("c", "approve"));
        var denied = assertThrows(ServiceException.class, () -> controller.decide("support", id, UUID.randomUUID(),
                new AssistantController.Review("t", "w", decision)));
        assertEquals(403, denied.getCode());
        var stale = assertThrows(ServiceException.class, () -> controller.decide("support", id, UUID.randomUUID(),
                new AssistantController.Review("t", "old", decision)));
        assertEquals(409, stale.getCode());
    }
}
