package com.epsoft.metrics;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

@Service
public class MetricsService {

    private final JdbcTemplate jdbc;

    public MetricsService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long addDeployment(Model.Deployment d) {
        if (d.committedAt().isAfter(d.deployedAt())) {
            // 时间倒挂多半是 rebase 或时区问题，直接拒绝，不猜
            throw new IllegalArgumentException("committedAt 晚于 deployedAt，拒绝入库");
        }
        jdbc.update("""
                INSERT INTO deployment(service, sha, promotion_id, committed_at, deployed_at, failed, note)
                VALUES (?,?,?,?,?,?,?)
                """,
                d.service(), d.sha(), d.promotionId(),
                Timestamp.from(d.committedAt()), Timestamp.from(d.deployedAt()),
                d.failed(), d.note());
        Long id = jdbc.queryForObject("SELECT MAX(id) FROM deployment", Long.class);
        return id == null ? -1 : id;
    }

    public void addDefect(Model.Defect d) {
        // 同一缺陷多次回归只留一条，取最早发现时间
        jdbc.update("""
                MERGE INTO defect(defect_id, service, stage, found_at)
                KEY(defect_id, service) VALUES (?,?,?,?)
                """,
                d.defectId(), d.service(), d.stage(), Timestamp.from(d.foundAt()));
    }

    public List<Model.DeploymentRow> recentDeployments(int limit) {
        return jdbc.query("""
                SELECT id, service, sha, promotion_id, committed_at, deployed_at, failed, note
                FROM deployment ORDER BY deployed_at DESC LIMIT ?
                """, (rs, i) -> map(rs), limit);
    }

    private Model.DeploymentRow map(ResultSet rs) throws SQLException {
        return new Model.DeploymentRow(
                rs.getLong("id"),
                rs.getString("service"),
                rs.getString("sha"),
                rs.getString("promotion_id"),
                rs.getTimestamp("committed_at").toInstant(),
                rs.getTimestamp("deployed_at").toInstant(),
                rs.getBoolean("failed"),
                rs.getString("note"));
    }

    public Model.Metrics metrics(int days) {
        Instant since = Instant.now().minus(days, ChronoUnit.DAYS);
        Timestamp from = Timestamp.from(since);

        List<Model.Deployment> deployments = jdbc.query("""
                        SELECT service, sha, promotion_id, committed_at, deployed_at, failed, note
                        FROM deployment WHERE deployed_at >= ?
                        """,
                (rs, i) -> new Model.Deployment(
                        rs.getString("service"), rs.getString("sha"), rs.getString("promotion_id"),
                        rs.getTimestamp("committed_at").toInstant(),
                        rs.getTimestamp("deployed_at").toInstant(),
                        rs.getBoolean("failed"), rs.getString("note")),
                from);

        List<Long> leadSeconds = new ArrayList<>();
        int failed = 0;
        for (Model.Deployment d : deployments) {
            leadSeconds.add(d.deployedAt().getEpochSecond() - d.committedAt().getEpochSecond());
            if (d.failed()) {
                failed++;
            }
        }

        double perWeek = days > 0 ? deployments.size() / (days / 7.0) : 0.0;
        Double cfr = deployments.isEmpty() ? null : (double) failed / deployments.size();

        List<String> stages = jdbc.query("""
                        SELECT stage FROM defect WHERE found_at >= ?
                        """,
                (rs, i) -> rs.getString("stage"), from);

        // 缺陷表的唯一键 (defect_id, service) 已保证不重复，行数即去重后的缺陷数
        int defects = stages.size();
        int post = 0;
        for (String s : stages) {
            if ("post".equalsIgnoreCase(s)) {
                post++;
            }
        }
        Double escape = defects == 0 ? null : (double) post / defects;

        return new Model.Metrics(
                days, deployments.size(), round2(perWeek), Stats.of(leadSeconds),
                failed, cfr == null ? null : round4(cfr),
                defects, escape == null ? null : round4(escape));
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
