package cn.iocoder.yudao.module.ragflow.controller.admin;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.ragflow.ConversationService;
import cn.iocoder.yudao.module.ragflow.RagflowClient;
import cn.iocoder.yudao.module.ragflow.WorkflowStudio;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@Validated
@RequestMapping("/ragflow")
@ApiAccessLog(requestEnable = false, responseEnable = false)
public class RagflowController {
    private final WorkflowStudio workspace;
    private final ConversationService conversations;
    private final RagflowClient engine;
    public RagflowController(WorkflowStudio workspace, ConversationService conversations, RagflowClient engine) {
        this.workspace = workspace; this.conversations = conversations; this.engine = engine;
    }

    public record Assistant(String code, String name) {}
    public record NewSession(@NotNull UUID requestId, @NotBlank @Size(max=64) String assistant,
                             @NotBlank @Size(max=120) String title) {}
    public record Question(@NotNull UUID requestId, @NotBlank @Size(max=8000) String question) {}

    @GetMapping("/assistants") @PreAuthorize("@ss.hasPermission('ragflow:assistant:use')")
    public CommonResult<List<Assistant>> assistants() {
        return success(workspace.scope().assistants().entrySet().stream()
                .map(e -> new Assistant(e.getKey(), e.getValue().name())).toList());
    }
    @GetMapping("/sessions") @PreAuthorize("@ss.hasPermission('ragflow:assistant:use')")
    public CommonResult<List<ConversationService.Session>> sessions() {
        return success(conversations.sessions(workspace.scope()));
    }
    @PostMapping("/sessions") @PreAuthorize("@ss.hasPermission('ragflow:assistant:use')")
    public CommonResult<ConversationService.Session> create(@Valid @RequestBody NewSession body) {
        return success(conversations.create(workspace.scope(), body.requestId(), body.assistant(), body.title().strip()));
    }
    @GetMapping("/sessions/{id}/messages") @PreAuthorize("@ss.hasPermission('ragflow:assistant:use')")
    public CommonResult<List<ConversationService.Turn>> history(@PathVariable UUID id) {
        return success(conversations.history(workspace.scope(), id));
    }
    @PostMapping("/sessions/{id}/messages") @PreAuthorize("@ss.hasPermission('ragflow:assistant:use')")
    public void ask(@PathVariable UUID id, @Valid @RequestBody Question body, HttpServletResponse response) throws IOException {
        conversations.stream(workspace.scope(), id, body.requestId(), body.question().strip(), response);
    }
    @GetMapping("/documents") @PreAuthorize("@ss.hasPermission('ragflow:knowledge:read')")
    public CommonResult<RagflowClient.Documents> documents(@RequestParam(defaultValue="1") @Min(1) int page,
            @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return success(engine.documents(workspace.scope(), page, size));
    }
    @PostMapping("/documents") @PreAuthorize("@ss.hasPermission('ragflow:knowledge:write')")
    public CommonResult<RagflowClient.Document> upload(@RequestParam MultipartFile file) throws IOException {
        return success(engine.upload(workspace.scope(), file));
    }
    @PostMapping("/documents/{id}/parse") @PreAuthorize("@ss.hasPermission('ragflow:knowledge:write')")
    public CommonResult<Boolean> parse(@PathVariable @Pattern(regexp="[A-Za-z0-9_-]{1,128}") String id) {
        engine.parse(workspace.scope(), id);
        return success(true);
    }
    @GetMapping("/documents/{id}/file") @PreAuthorize("@ss.hasPermission('ragflow:knowledge:read')")
    public void file(@PathVariable @Pattern(regexp="[A-Za-z0-9_-]{1,128}") String id, HttpServletResponse response) {
        engine.download(workspace.scope(), id, response);
    }
}
