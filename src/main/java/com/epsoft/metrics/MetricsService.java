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

    // ---------------------------------------------------------------- 写入

    public long addDeployment(Model.Deployment d) {
        if (d.committedAt().isAfter(d.deployedAt())) {
            // 时间倒挂多半是 rebase 或时区问题，直接拒绝，不猜
            throw new IllegalArgumentException("committedAt 晚于 deployedAt，拒绝入库");
        }
        if (d.requirementAt() != null && d.requirementAt().isAfter(d.deployedAt())) {
            throw new IllegalArgumentException("requirementAt 晚于 deployedAt，拒绝入库");
        }
        jdbc.update("""
                INSERT INTO deployment(service, sha, promotion_id, committed_at, deployed_at, failed, note, requirement_at)
                VALUES (?,?,?,?,?,?,?,?)
                """,
                d.service(), d.sha(), d.promotionId(),
                Timestamp.from(d.committedAt()), Timestamp.from(d.deployedAt()),
                d.failed(), d.note(),
                d.requirementAt() == null ? null : Timestamp.from(d.requirementAt()));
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

    // ---------------------------------------------------------------- 查询

    public List<Model.DeploymentRow> recentDeployments(int limit) {
        return jdbc.query("""
                SELECT id, service, sha, promotion_id, committed_at, deployed_at, failed, note, requirement_at
                FROM deployment ORDER BY deployed_at DESC LIMIT ?
                """, (rs, i) -> mapRow(rs), limit);
    }

    private Model.DeploymentRow mapRow(ResultSet rs) throws SQLException {
        return new Model.DeploymentRow(
                rs.getLong("id"),
                rs.getString("service"),
                rs.getString("sha"),
                rs.getString("promotion_id"),
                rs.getTimestamp("committed_at").toInstant(),
                rs.getTimestamp("deployed_at").toInstant(),
                rs.getBoolean("failed"),
                rs.getString("note"),
                rs.getTimestamp("requirement_at") == null ? null : rs.getTimestamp("requirement_at").toInstant());
    }

    /** 窗口内出现过的服务及部署数，看板下拉用。 */
    public List<Model.ServiceCount> servicesIn(int days) {
        Timestamp from = Timestamp.from(since(days));
        return jdbc.query("""
                SELECT service, COUNT(*) AS c FROM deployment
                WHERE deployed_at >= ? GROUP BY service ORDER BY c DESC, service
                """, (rs, i) -> new Model.ServiceCount(rs.getString("service"), rs.getLong("c")), from);
    }

    /** 窗口内的部署。指标与导出共用这一份取数，保证两边口径不会分叉。 */
    public List<Model.Deployment> deploymentsIn(int days) {
        return deploymentsIn(days, null);
    }

    /** service 为 null 时返回全部服务。 */
    public List<Model.Deployment> deploymentsIn(int days, String service) {
        Timestamp from = Timestamp.from(since(days));
        String where = service == null ? "WHERE deployed_at >= ?" : "WHERE deployed_at >= ? AND service = ?";
        Object[] args = service == null ? new Object[]{from} : new Object[]{from, service};
        String sql = "SELECT service, sha, promotion_id, committed_at, deployed_at, failed, note, requirement_at"
                + " FROM deployment " + where + " ORDER BY deployed_at";
        return jdbc.query(sql,
                (rs, i) -> new Model.Deployment(
                        rs.getString("service"), rs.getString("sha"), rs.getString("promotion_id"),
                        rs.getTimestamp("committed_at").toInstant(),
                        rs.getTimestamp("deployed_at").toInstant(),
                        rs.getBoolean("failed"), rs.getString("note"),
                        rs.getTimestamp("requirement_at") == null ? null : rs.getTimestamp("requirement_at").toInstant()),
                args);
    }

    public List<Model.Defect> defectsIn(int days) {
        return defectsIn(days, null);
    }

    public List<Model.Defect> defectsIn(int days, String service) {
        Timestamp from = Timestamp.from(since(days));
        String where = service == null ? "WHERE found_at >= ?" : "WHERE found_at >= ? AND service = ?";
        Object[] args = service == null ? new Object[]{from} : new Object[]{from, service};
        String sql = "SELECT defect_id, service, stage, found_at"
                + " FROM defect " + where + " ORDER BY found_at";
        return jdbc.query(sql,
                (rs, i) -> new Model.Defect(
                        rs.getString("defect_id"), rs.getString("service"),
                        rs.getString("stage"), rs.getTimestamp("found_at").toInstant()),
                args);
    }

    /** 最近缺陷，看板用。与 defectsIn 分开：一个按时间窗，一个按条数。 */
    public List<Model.Defect> recentDefects(int limit) {
        return jdbc.query("""
                        SELECT defect_id, service, stage, found_at
                        FROM defect ORDER BY found_at DESC LIMIT ?
                        """,
                (rs, i) -> new Model.Defect(
                        rs.getString("defect_id"), rs.getString("service"),
                        rs.getString("stage"), rs.getTimestamp("found_at").toInstant()),
                limit);
    }

    private static Instant since(int days) {
        return Instant.now().minus(days, ChronoUnit.DAYS);
    }

    // ---------------------------------------------------------------- 指标

    public Model.Metrics metrics(int days) {
        return metrics(days, null);
    }

    public Model.Metrics metrics(int days, String service) {
        List<Model.Deployment> deployments = deploymentsIn(days, service);

        List<Long> leadSeconds = new ArrayList<>();   // 部署前置：commit -> 生效
        List<Long> deliverySeconds = new ArrayList<>(); // 需求交付：需求 -> 生效
        int failed = 0;
        for (Model.Deployment d : deployments) {
            leadSeconds.add(d.deployedAt().getEpochSecond() - d.committedAt().getEpochSecond());
            if (d.requirementAt() != null) {
                deliverySeconds.add(d.deployedAt().getEpochSecond() - d.requirementAt().getEpochSecond());
            }
            if (d.failed()) {
                failed++;
            }
        }

        double perWeek = days > 0 ? deployments.size() / (days / 7.0) : 0.0;
        Double cfr = deployments.isEmpty() ? null : (double) failed / deployments.size();

        List<Model.Defect> defects = defectsIn(days, service);
        int post = 0;
        for (Model.Defect d : defects) {
            if ("post".equalsIgnoreCase(d.stage())) {
                post++;
            }
        }
        Double escape = defects.isEmpty() ? null : (double) post / defects.size();

        return new Model.Metrics(
                days, service, servicesIn(days).size(),
                deployments.size(), round2(perWeek), Stats.of(leadSeconds),
                failed, cfr == null ? null : round4(cfr),
                defects.size(), escape == null ? null : round4(escape),
                Stats.of(deliverySeconds), deliverySeconds.size());
    }

    // ---------------------------------------------------------------- 导出
    // 列名与 baseline-kit 的 failures.csv / defects.csv 逐字一致，下载后可直接喂给 compare.py。

    public String failuresCsv(int days) {
        return failuresCsv(days, null);
    }

    public String failuresCsv(int days, String service) {
        StringBuilder sb = new StringBuilder("\uFEFFpromotion_id,service,failed\r\n");
        for (Model.Deployment d : deploymentsIn(days, service)) {
            sb.append(csv(d.promotionId())).append(',')
                    .append(csv(d.service())).append(',')
                    .append(d.failed() ? '1' : '0').append("\r\n");
        }
        return sb.toString();
    }

    public String defectsCsv(int days) {
        return defectsCsv(days, null);
    }

    public String defectsCsv(int days, String service) {
        StringBuilder sb = new StringBuilder("\uFEFFdefect_id,service,found_stage,first_seen\r\n");
        for (Model.Defect d : defectsIn(days, service)) {
            sb.append(csv(d.defectId())).append(',')
                    .append(csv(d.service())).append(',')
                    .append(csv(d.stage())).append(',')
                    .append(d.foundAt()).append("\r\n");
        }
        return sb.toString();
    }

    /** 字段含逗号、引号或换行时按 RFC 4180 加引号。 */
    static String csv(String raw) {
        if (raw == null) {
            return "";
        }
        if (raw.indexOf(',') < 0 && raw.indexOf('"') < 0 && raw.indexOf('\n') < 0) {
            return raw;
        }
        return '"' + raw.replace("\"", "\"\"") + '"';
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
