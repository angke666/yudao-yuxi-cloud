package cn.iocoder.yudao.module.ragflow.controller.admin;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ragflow.AnswerArtifactService;
import cn.iocoder.yudao.module.ragflow.WorkflowStudio;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

@RestController
@RequestMapping("/ragflow")
@PreAuthorize("@ss.hasPermission('ragflow:assistant:use')")
public class AnswerArtifactController {
    public record ExportRequest(@NotBlank String format) {}

    private final AnswerArtifactService artifacts;
    private final WorkflowStudio workspace;

    public AnswerArtifactController(AnswerArtifactService artifacts, WorkflowStudio workspace) {
        this.artifacts = artifacts;
        this.workspace = workspace;
    }

    @PostMapping("/sessions/{session}/messages/{turn}/exports")
    public CommonResult<AnswerArtifactService.Artifact> create(
            @PathVariable UUID session,
            @PathVariable UUID turn,
            @Valid @RequestBody ExportRequest request) {
        return success(artifacts.create(workspace.scope(), session, turn, request.format()));
    }

    @GetMapping("/exports/{id}")
    public CommonResult<AnswerArtifactService.Artifact> status(@PathVariable UUID id) {
        return success(artifacts.metadata(workspace.scope(), id));
    }

    @GetMapping("/exports/{id}/content")
    public void download(@PathVariable UUID id, HttpServletResponse response) throws IOException {
        var file = artifacts.download(workspace.scope(), id);
        response.setContentType(file.mediaType());
        if (file.mediaType().startsWith("text/"))
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLengthLong(file.content().length);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Content-Security-Policy", "sandbox");
        response.setHeader(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment()
                        .filename(file.artifact().filename(), StandardCharsets.UTF_8)
                        .build()
                        .toString());
        response.getOutputStream().write(file.content());
    }
}
