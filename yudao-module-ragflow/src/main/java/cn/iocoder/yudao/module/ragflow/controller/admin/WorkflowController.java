package cn.iocoder.yudao.module.ragflow.controller.admin;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ragflow.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/ragflow")
@Validated
@ApiAccessLog(requestEnable = false, responseEnable = false)
public class WorkflowController {
    private final WorkflowStudio studio;
    private final RagflowClient engine;

    public WorkflowController(WorkflowStudio studio, RagflowClient engine) {
        this.studio = studio;
        this.engine = engine;
    }

    public record Create(
            @NotBlank @Pattern(regexp = "[a-z][a-z0-9_-]{1,63}") String code,
            @NotBlank @Size(max = 100) String name,
            @NotNull @Size(max = 500) String description,
            @NotNull @Pattern(regexp = "knowledge|reply") String template) {}

    public record Draft(
            @Min(1) long revision,
            @NotBlank @Size(max = 100) String name,
            @NotNull @Size(max = 500) String description,
            @NotNull StudioGraph.Graph graph) {}

    public record Revision(@Min(1) long revision) {}

    public record Test(@Min(1) long revision, @NotBlank @Size(max = 8000) String question) {}

    public record Input(@NotBlank @Size(max = 8000) String question) {}

    @GetMapping("/studio/workflows")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:open')")
    public CommonResult<List<WorkflowStudio.Card>> list() {
        return success(studio.list(studio.scope()));
    }

    public record OfficialDraft(@jakarta.validation.constraints.Positive long revision,
                                @jakarta.validation.constraints.NotNull com.fasterxml.jackson.databind.JsonNode dsl) {}

    public record NodePreview(@jakarta.validation.constraints.Positive long revision,
                              @jakarta.validation.constraints.NotNull com.fasterxml.jackson.databind.JsonNode dsl,
                              @jakarta.validation.constraints.NotBlank String node,
                              boolean formOnly, com.fasterxml.jackson.databind.JsonNode arguments) {}

    @PostMapping("/studio/workflows/{code}/component-preview")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:edit')")
    public CommonResult<com.fasterxml.jackson.databind.JsonNode> componentPreview(@PathVariable String code, @Valid @RequestBody NodePreview body) {
        return success(studio.componentPreview(studio.scope(),code,body.revision(),body.dsl(),body.node(),body.formOnly(),body.arguments()));
    }

    @GetMapping("/studio/workflows/{code}/canvas")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:open')")
    public CommonResult<WorkflowStudio.CanvasView> official(@PathVariable String code) {
        return success(studio.officialCanvas(studio.scope(), code));
    }

    @PutMapping("/studio/workflows/{code}/canvas")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:edit')")
    public CommonResult<WorkflowStudio.CanvasView> saveOfficial(@PathVariable String code, @Valid @RequestBody OfficialDraft body) {
        return success(studio.saveOfficial(studio.scope(), code, body.revision(), body.dsl()));
    }

    @GetMapping("/studio/workflows/{code}")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:open')")
    public CommonResult<WorkflowStudio.Detail> detail(@PathVariable String code) {
        return success(studio.detail(studio.scope(), code));
    }

    @PostMapping("/studio/workflows")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:edit')")
    public CommonResult<WorkflowStudio.Detail> create(@Valid @RequestBody Create body) {
        return success(
                studio.create(
                        studio.scope(),
                        body.code(),
                        body.name(),
                        body.description(),
                        body.template()));
    }

    @PutMapping("/studio/workflows/{code}")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:edit')")
    public CommonResult<WorkflowStudio.Detail> save(
            @PathVariable String code, @Valid @RequestBody Draft body) {
        return success(
                studio.save(
                        studio.scope(),
                        code,
                        body.revision(),
                        body.name(),
                        body.description(),
                        body.graph()));
    }

    @PostMapping("/studio/workflows/{code}/test")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:edit')")
    public CommonResult<WorkflowStudio.Trial> test(
            @PathVariable String code, @Valid @RequestBody Test body) {
        return success(studio.test(studio.scope(), code, body.revision(), body.question()));
    }

    @PostMapping("/studio/workflows/{code}/publish")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:publish')")
    public CommonResult<WorkflowStudio.Detail> publish(
            @PathVariable String code, @Valid @RequestBody Revision body) {
        return success(studio.publish(studio.scope(), code, body.revision()));
    }

    @PostMapping("/studio/workflows/{code}/import")
    @PreAuthorize("@ss.hasPermission('ragflow:studio:publish')")
    public CommonResult<WorkflowStudio.Detail> importVersion(
            @PathVariable String code, @Valid @RequestBody Revision body) {
        return success(studio.importEngineVersion(studio.scope(), code, body.revision()));
    }

    @GetMapping("/workflows")
    @PreAuthorize("@ss.hasPermission('ragflow:assistant:use')")
    public CommonResult<List<WorkflowStudio.Catalog>> available() {
        return success(studio.published(studio.scope()));
    }

    @PostMapping("/workflows/{code}/run")
    @PreAuthorize("@ss.hasPermission('ragflow:assistant:use')")
    public CommonResult<WorkflowStudio.Trial> run(
            @PathVariable String code, @Valid @RequestBody Input body) {
        var s = studio.scope();
        String agent = s.assistant(code).agentId();
        String sid = engine.newSession(s, agent);
        var steps = new ArrayList<RagflowClient.Step>();
        var reply = engine.runPublished(s, agent, sid, body.question(), steps::add);
        return success(new WorkflowStudio.Trial(reply.text(), reply.sources(), steps, 0));
    }

    @GetMapping("/models")
    @PreAuthorize("@ss.hasPermission('ragflow:model:read')")
    public CommonResult<List<RagflowClient.Model>> models() {
        return success(engine.models(studio.scope()));
    }

    @PostMapping("/knowledge/retrieval")
    @PreAuthorize("@ss.hasPermission('ragflow:knowledge:read')")
    public CommonResult<List<RagflowClient.Source>> search(@Valid @RequestBody Input body) {
        return success(engine.retrieve(studio.scope(), body.question()));
    }
}
