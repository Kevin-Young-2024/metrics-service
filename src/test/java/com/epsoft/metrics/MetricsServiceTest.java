package com.epsoft.metrics;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.*;

class MetricsServiceTest {

    private MetricsService service;
    private EmbeddedDatabase db;

    @BeforeEach
    void setUp() {
        db = new EmbeddedDatabaseBuilder()
                .generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2)
                .build();
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(db);
        service = new MetricsService(new JdbcTemplate(db));
    }

    private void deploy(int index, int leadHours, boolean failed) {
        Instant committed = Instant.parse("2026-09-01T00:00:00Z").plus(index * 2L, ChronoUnit.DAYS);
        service.addDeployment(new Model.Deployment(
                "order-svc", String.format("%012d", index), "p-" + index,
                committed, committed.plus(leadHours, ChronoUnit.HOURS), failed, null));
    }

    @Test
    void leadTimeMatchesThePythonReference() {
        // 与 baseline-kit 自检同一组数据：lead 2 到 13 小时，共 12 条
        for (int i = 0; i < 12; i++) {
            deploy(i, 2 + i, false);
        }
        Model.Metrics m = service.metrics(3650);

        assertEquals(12, m.deployments());
        assertEquals(7.5 * 3600, m.leadTime().p50(), 0.5);
        assertEquals(11.9 * 3600, m.leadTime().p90(), 0.5);
        assertEquals(13.0 * 3600, m.leadTime().max(), 0.5);
    }

    @Test
    void changeFailRateUsesDeploymentsAsDenominator() {
        for (int i = 0; i < 20; i++) {
            deploy(i, 4, i < 3);
        }
        Model.Metrics m = service.metrics(3650);

        assertEquals(20, m.deployments());
        assertEquals(3, m.failedDeployments());
        assertEquals(0.15, m.changeFailRate(), 0.0001);
    }

    @Test
    void defectIsDeduplicatedByDefectId() {
        Instant t = Instant.parse("2026-10-01T10:00:00Z");
        service.addDefect(new Model.Defect("D1", "order-svc", "pre", t));
        service.addDefect(new Model.Defect("D2", "order-svc", "post", t));
        service.addDefect(new Model.Defect("D2", "order-svc", "post", t.plus(3, ChronoUnit.DAYS)));
        service.addDefect(new Model.Defect("D3", "order-svc", "pre", t));

        Model.Metrics m = service.metrics(3650);
        assertEquals(3, m.defects());
        assertEquals(1.0 / 3.0, m.defectEscapeRate(), 0.0001);
    }

    @Test
    void emptyWindowReturnsNullNotZero() {
        Model.Metrics m = service.metrics(84);
        assertEquals(0, m.deployments());
        assertNull(m.leadTime().p50(), "无样本时分位数必须是 null，不能是 0");
        assertNull(m.changeFailRate());
        assertNull(m.defectEscapeRate());
    }

    @Test
    void reversedTimestampIsRejected() {
        Instant deployed = Instant.parse("2026-09-01T10:00:00Z");
        Model.Deployment bad = new Model.Deployment(
                "order-svc", "abc", "p-1", deployed.plus(2, ChronoUnit.HOURS), deployed, false, null);
        assertThrows(IllegalArgumentException.class, () -> service.addDeployment(bad));
    }
    // ---------------- 导出（PRD: docs/PRD-csv-export.md） ----------------

    @Test
    void failuresCsvMatchesBaselineKitColumns() {
        deploy(0, 4, true);
        deploy(1, 5, false);

        String[] lines = service.failuresCsv(3650).replace("\uFEFF", "").split("\r\n", -1);

        assertEquals("promotion_id,service,failed", lines[0], "列名必须与 baseline-kit 逐字一致");
        assertEquals("p-0,order-svc,1", lines[1], "failed 输出 1 而不是 true");
        assertEquals("p-1,order-svc,0", lines[2], "failed 输出 0 而不是 false");
        assertEquals("", lines[3], "以 CRLF 结尾");
    }

    @Test
    void defectsCsvUsesPrePostAndDeduplicates() {
        Instant t = Instant.parse("2026-10-01T10:00:00Z");
        service.addDefect(new Model.Defect("D1", "order-svc", "pre", t));
        service.addDefect(new Model.Defect("D2", "order-svc", "post", t.plus(1, ChronoUnit.DAYS)));
        service.addDefect(new Model.Defect("D2", "order-svc", "post", t.plus(2, ChronoUnit.DAYS)));

        String[] lines = service.defectsCsv(3650).replace("\uFEFF", "").split("\r\n", -1);

        assertEquals("defect_id,service,found_stage,first_seen", lines[0]);
        assertEquals(4, lines[1].split(",").length, "四列：id, service, stage, 时间");
        assertTrue(lines[1].contains(",pre,"), "阶段输出 pre");
        assertTrue(lines[2].contains(",post,"), "阶段输出 post");
        assertEquals("", lines[3], "重复的 D2 已去重，只有两行数据");
    }

    @Test
    void emptyExportStillReturnsHeader() {
        String csv = service.failuresCsv(84);
        String[] lines = csv.replace("\uFEFF", "").split("\r\n", -1);
        assertEquals(2, lines.length, "只有表头加一个空行，不是 404 也不是空文件");
        assertEquals("promotion_id,service,failed", lines[0]);
    }

    @Test
    void exportRowCountMatchesMetrics() {
        deploy(0, 3, false);
        deploy(1, 3, true);
        deploy(2, 3, false);

        long rows = service.failuresCsv(3650).replace("\uFEFF", "").split("\r\n", -1).length - 2L;
        assertEquals(service.metrics(3650).deployments(), rows, "导出与指标必须同一份取数");
    }

    @Test
    void csvEscapesSpecialCharacters() {
        assertEquals("plain", MetricsService.csv("plain"));
        assertEquals("\"a,b\"", MetricsService.csv("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", MetricsService.csv("say \"hi\""));
        assertEquals("", MetricsService.csv(null));
    }
    // ---------------- 缺陷列表（feat/defect-list） ----------------

    @Test
    void recentDefectsReturnsNewestFirstAndHonoursLimit() {
        Instant base = Instant.parse("2026-10-01T10:00:00Z");
        service.addDefect(new Model.Defect("D-early", "svc", "pre", base));
        service.addDefect(new Model.Defect("D-mid", "svc", "pre", base.plus(1, ChronoUnit.DAYS)));
        service.addDefect(new Model.Defect("D-late", "svc", "post", base.plus(2, ChronoUnit.DAYS)));

        var all = service.recentDefects(10);
        assertEquals(3, all.size());
        assertEquals("D-late", all.get(0).defectId(), "最近的在最前");
        assertEquals("D-early", all.get(2).defectId());

        var top2 = service.recentDefects(2);
        assertEquals(2, top2.size(), "limit 生效");
        assertEquals("D-late", top2.get(0).defectId());
    }

    @Test
    void recentDefectsOnEmptyTableIsEmptyNotNull() {
        var rows = service.recentDefects(10);
        assertNotNull(rows);
        assertTrue(rows.isEmpty());
    }
}
