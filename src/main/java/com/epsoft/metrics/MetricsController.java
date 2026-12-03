package com.epsoft.metrics;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api")
public class MetricsController {

    private final MetricsService service;

    public MetricsController(MetricsService service) {
        this.service = service;
    }

    @PostMapping("/deployments")
    @ResponseStatus(HttpStatus.CREATED)
    public Object addDeployment(@RequestBody Model.Deployment d) {
        require(d.service(), "service");
        require(d.sha(), "sha");
        if (d.committedAt() == null || d.deployedAt() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "committedAt 与 deployedAt 必填");
        }
        try {
            return java.util.Map.of("id", service.addDeployment(d));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/defects")
    @ResponseStatus(HttpStatus.CREATED)
    public Object addDefect(@RequestBody Model.Defect d) {
        require(d.defectId(), "defectId");
        require(d.service(), "service");
        String stage = d.stage() == null ? "" : d.stage().toLowerCase(Locale.ROOT);
        if (!Model.validStages().contains(stage)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "stage 只接受 pre 或 post");
        }
        if (d.foundAt() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "foundAt 必填");
        }
        service.addDefect(new Model.Defect(d.defectId(), d.service(), stage, d.foundAt()));
        return java.util.Map.of("ok", true);
    }

    @GetMapping("/metrics")
    public Model.Metrics metrics(@RequestParam(defaultValue = "84") int days) {
        if (days <= 0 || days > 3650) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "days 取 1 到 3650");
        }
        return service.metrics(days);
    }

    @GetMapping("/deployments")
    public List<Model.DeploymentRow> deployments(@RequestParam(defaultValue = "20") int limit) {
        return service.recentDeployments(Math.min(Math.max(limit, 1), 200));
    }

    @GetMapping("/ping")
    public Object ping() {
        return java.util.Map.of("ok", true, "app", "metrics-service");
    }

    private void require(String v, String name) {
        if (v == null || v.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, name + " 必填");
        }
    }
}
