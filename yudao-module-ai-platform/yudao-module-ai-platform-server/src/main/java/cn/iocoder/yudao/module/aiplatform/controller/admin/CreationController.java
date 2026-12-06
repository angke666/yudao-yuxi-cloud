package cn.iocoder.yudao.module.aiplatform.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.aiplatform.api.creation.Creation;
import cn.iocoder.yudao.module.aiplatform.creation.CreationService;
import cn.iocoder.yudao.module.aiplatform.creation.WorkshopProperties;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/ai-platform/creation")
@PreAuthorize("@ss.hasPermission('ai-platform:creation:use')")
public class CreationController {
    private final WorkshopProperties settings;
    private final CreationService service;

    public CreationController(WorkshopProperties settings, CreationService service) {
        this.settings = settings;
        this.service = service;
    }

    @GetMapping("/kinds")
    public CommonResult<List<Creation.Kind>> kinds() {
        return success(settings.currentActor("creation").binding().getAgents().keySet().stream().sorted().toList());
    }

    @PostMapping("/works")
    public CommonResult<Creation.Work> create(@RequestHeader("Idempotency-Key") UUID intent, @RequestBody Creation.Request body) {
        return success(service.create(settings.currentActor("creation"), intent, body));
    }

    @GetMapping("/works")
    public CommonResult<Creation.Page> list(@RequestParam Creation.Kind kind, @RequestParam(required=false) UUID after,
            @RequestParam(defaultValue="20") int limit) {
        return success(service.list(settings.currentActor("creation"), kind, after, limit));
    }

    @GetMapping("/works/{id}")
    public CommonResult<Creation.Work> read(@PathVariable UUID id) {
        return success(service.read(settings.currentActor("creation"), id));
    }

    @GetMapping(value="/works/{id}/events", produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    public void stream(@PathVariable UUID id, @RequestHeader(value="Last-Event-ID", required=false) String cursor,
            HttpServletResponse response) throws IOException {
        service.stream(settings.currentActor("creation"), id, cursor, response);
    }

    @PostMapping("/works/{id}/cancel")
    public CommonResult<Boolean> cancel(@PathVariable UUID id, @RequestHeader("Idempotency-Key") UUID intent) {
        service.cancel(settings.currentActor("creation"), id, intent);
        return success(true);
    }

    @DeleteMapping("/works/{id}")
    public CommonResult<Boolean> archive(@PathVariable UUID id) {
        service.archive(settings.currentActor("creation"), id);
        return success(true);
    }
}
