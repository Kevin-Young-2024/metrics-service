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
}
