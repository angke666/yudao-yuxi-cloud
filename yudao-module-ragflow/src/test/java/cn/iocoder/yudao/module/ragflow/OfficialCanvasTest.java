package cn.iocoder.yudao.module.ragflow;

import static org.junit.jupiter.api.Assertions.*;

import cn.iocoder.yudao.framework.common.exception.ServiceException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

import java.util.*;

class OfficialCanvasTest {
    private final ObjectMapper json = new ObjectMapper();
    private final OfficialCanvas official = new OfficialCanvas(json);
    private final StudioGraph basic = new StudioGraph(json);
    private final RagflowProperties.Binding binding = new RagflowProperties.Binding();
    private final RagflowProperties.Scope scope = new RagflowProperties.Scope(12, 8, binding);

    OfficialCanvasTest() {
        binding.setDatasetId("fixture-dataset");
        binding.setTools(
                Map.of(
                        "ticket",
                        new RagflowProperties.BusinessTool(
                                "客户工单", "https://service.example/ticket", "q", "fixture-only")));
    }

    private ObjectNode simple() {
        return basic.compile(null, basic.initial("reply"), scope, Set.of(), false);
    }

    @Test
    void preservesLoopParametersAndParentRelationshipThroughReload() {
        var raw = simple();
        var loop = raw.withObject("/components/Loop:Test");
        loop.putArray("upstream").add("begin");
        loop.putArray("downstream");
        loop.withObject("/obj").put("component_name", "Loop");
        loop.withObject("/obj/params").put("maximum_loop_count", 3);
        var ui =
                raw.withArray("/graph/nodes")
                        .addObject()
                        .put("id", "Loop:Test")
                        .put("type", "loopNode");
        ui.withObject("/position").put("x", 14).put("y", 55);
        var data = ui.withObject("/data").put("label", "Loop").put("name", "三次");
        data.withObject("/form").put("maximum_loop_count", 3);
        raw.withObject("/components/Message:Reply").put("parent_id", "Loop:Test");
        for (var n : raw.withArray("/graph/nodes"))
            if ("Message:Reply".equals(n.path("id").asText()))
                ((ObjectNode) n).put("parentId", "Loop:Test");
        var view = official.view(raw, scope, Set.of());
        var saved = official.save(view, raw, scope, Set.of());
        var execute = official.execute(saved, scope, Set.of());
        assertEquals(
                3, execute.at("/components/Loop:Test/obj/params/maximum_loop_count").intValue());
        assertEquals("Loop:Test", execute.at("/components/Message:Reply/parent_id").asText());
        assertEquals(view, official.view(saved, scope, Set.of()));
        assertFalse(execute.has("_yudao_official"));
    }

    @Test
    void onlyTheExecutableContainsTheRegisteredToolCredential() {
        var graph = basic.initial("reply");
        var nodes = new ArrayList<>(graph.nodes());
        nodes.add(
                new StudioGraph.Node(
                        "Invoke:Ticket",
                        "Invoke",
                        "查工单",
                        20,
                        30,
                        json.createObjectNode().put("tool", "ticket")));
        var edges =
                List.of(
                        new StudioGraph.Edge("begin", "Invoke:Ticket", "next"),
                        new StudioGraph.Edge("Invoke:Ticket", "Message:Reply", "next"));
        var raw =
                basic.compile(
                        null, new StudioGraph.Graph(nodes, edges, ""), scope, Set.of(), false);
        var view = official.view(raw, scope, Set.of());
        assertFalse(view.toString().contains("service.example"));
        assertFalse(view.toString().contains("fixture-only"));
        var draft = official.save(view, raw, scope, Set.of());
        assertFalse(draft.toString().contains("fixture-only"));
        var live = official.execute(draft, scope, Set.of());
        assertEquals(
                "Bearer fixture-only",
                live.at("/components/Invoke:Ticket/obj/params/headers/Authorization").asText());
        assertFalse(live.path("graph").toString().contains("fixture-only"));
    }

    @Test
    void designRemainsBoundToTheCurrentTenantResources() {
        var raw = basic.compile(null, basic.initial("knowledge"), scope, Set.of(), false);
        var view = official.view(raw, scope, Set.of());
        for (var n : view.path("components"))
            if ("Agent".equals(n.at("/obj/component_name").asText())) {
                var p = (ObjectNode) n.at("/obj/params/tools/0/params");
                p.putArray("dataset_ids").add("outside-scope");
            }
        assertThrows(ServiceException.class, () -> official.save(view, raw, scope, Set.of()));
        assertEquals(
                "fixture-dataset",
                raw.at("/components/Agent:Guide/obj/params/tools/0/params/dataset_ids/0").asText());
    }
}
