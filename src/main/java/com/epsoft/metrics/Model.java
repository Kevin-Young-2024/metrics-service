package com.epsoft.metrics;

import java.time.Instant;
import java.util.List;

/** 领域对象，全部用 record，与调研报告里的写法保持一致。 */
public final class Model {

    private Model() {
    }

    /**
     * 一次部署。committedAt 是代码合入主干的时间，deployedAt 是生产生效的时间，
     * 两者之差即 lead time。failed 表示这次部署造成了生产降级且需要补救。
     */
    public record Deployment(
            String service,
            String sha,
            String promotionId,
            Instant committedAt,
            Instant deployedAt,
            boolean failed,
            String note,
            Instant requirementAt) {   // 需求提出时间，可空；为空表示这条不计入交付时间

        public Deployment(String service, String sha, String promotionId,
                          Instant committedAt, Instant deployedAt, boolean failed, String note) {
            this(service, sha, promotionId, committedAt, deployedAt, failed, note, null);
        }
    }

    /** 一个缺陷。stage 只认 pre（上线前发现）/ post（上线后发现）。 */
    public record Defect(
            String defectId,
            String service,
            String stage,
            Instant foundAt) {
    }

    /** 分位数统计，单位秒。样本为空时三个值均为 null，不返回 0。 */
    public record Stats(int count, Double p50, Double p90, Double max) {
    }

    public record Metrics(
            int days,
            String service,          // 本次统计限定在哪个服务；null 表示全部
            int serviceCount,        // 窗口内出现的服务数，提醒"这是混算的"
            int deployments,
            double perWeek,
            Stats leadTime,
            int failedDeployments,
            Double changeFailRate,
            int defects,
            Double defectEscapeRate,
            Stats deliveryTime,          // 需求提出到生产生效，只统计有 requirementAt 的样本
            int deliverySamples) {
    }

    public record DeploymentRow(
            long id, String service, String sha, String promotionId,
            Instant committedAt, Instant deployedAt, boolean failed, String note,
            Instant requirementAt) {   // 可空，为空表示这条没记需求时间
    }

    /** 一个服务及其部署数，看板下拉用。 */
    public record ServiceCount(String service, long deployments) {
    }

    public static List<String> validStages() {
        return List.of("pre", "post");
    }
}
