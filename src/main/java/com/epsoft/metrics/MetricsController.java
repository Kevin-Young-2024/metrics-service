package com.epsoft.metrics;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class MetricsController {

    private final MetricsService service;

    public MetricsController(MetricsService service) {
        this.service = service;
    }

    // ---------------------------------------------------------------- 写入

    @PostMapping("/deployments")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> addDeployment(@RequestBody Model.Deployment d) {
        require(d.service(), "service");
        require(d.sha(), "sha");
        if (d.committedAt() == null || d.deployedAt() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "committedAt 与 deployedAt 必填");
        }
        try {
            return Map.of("id", service.addDeployment(d));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @PostMapping("/defects")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> addDefect(@RequestBody Model.Defect d) {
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
        return Map.of("ok", true);
    }

    // ---------------------------------------------------------------- 查询

    @GetMapping("/metrics")
    public Model.Metrics metrics(@RequestParam(defaultValue = "84") int days) {
        return service.metrics(validateDays(days));
    }

    @GetMapping("/deployments")
    public List<Model.DeploymentRow> deployments(@RequestParam(defaultValue = "20") int limit) {
        return service.recentDeployments(Math.min(Math.max(limit, 1), 200));
    }

    @GetMapping("/defects")
    public List<Model.Defect> defects(@RequestParam(defaultValue = "20") int limit) {
        // 缺陷对象里没有主键，按缺陷号去重后返回，顺序为最近发现在前
        return service.recentDefects(Math.min(Math.max(limit, 1), 200));
    }

    @GetMapping("/ping")
    public Map<String, Object> ping() {
        return Map.of("ok", true, "app", "metrics-service");
    }

    // ---------------------------------------------------------------- 导出
    // 列名与 baseline-kit 的 failures.csv / defects.csv 一致，下载后可直接喂给 compare.py。

    @GetMapping(value = "/export/failures.csv", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<byte[]> exportFailures(@RequestParam(defaultValue = "84") int days) {
        return csv("failures.csv", service.failuresCsv(validateDays(days)));
    }

    @GetMapping(value = "/export/defects.csv", produces = "text/csv;charset=UTF-8")
    public ResponseEntity<byte[]> exportDefects(@RequestParam(defaultValue = "84") int days) {
        return csv("defects.csv", service.defectsCsv(validateDays(days)));
    }

    // ---------------------------------------------------------------- 内部

    private ResponseEntity<byte[]> csv(String filename, String body) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .body(body.getBytes(StandardCharsets.UTF_8));
    }

    private int validateDays(int days) {
        if (days <= 0 || days > 3650) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "days 取 1 到 3650");
        }
        return days;
    }

    private void require(String v, String name) {
        if (v == null || v.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, name + " 必填");
        }
    }
}
