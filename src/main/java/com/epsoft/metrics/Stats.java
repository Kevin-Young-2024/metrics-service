package com.epsoft.metrics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 分位数计算，与 baseline-kit 里 Python 版本的算法一致：
 * 线性插值，q 取 0 到 100。空样本返回 count=0，三个值均为 null。
 * 两边算法必须一致，否则同一批数据会算出两个数，交叉验证就失去意义。
 */
public final class Stats {

    private Stats() {
    }

    public static Model.Stats of(List<Long> values) {
        if (values == null || values.isEmpty()) {
            return new Model.Stats(0, null, null, null);
        }
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return new Model.Stats(
                sorted.size(),
                percentile(sorted, 50),
                percentile(sorted, 90),
                (double) sorted.get(sorted.size() - 1));
    }

    static Double percentile(List<Long> sorted, double q) {
        int n = sorted.size();
        if (n == 0) {
            return null;
        }
        if (n == 1) {
            return (double) sorted.get(0);
        }
        double k = (n - 1) * (q / 100.0);
        int lo = (int) Math.floor(k);
        int hi = Math.min(lo + 1, n - 1);
        double frac = k - lo;
        return sorted.get(lo) + (sorted.get(hi) - sorted.get(lo)) * frac;
    }
}
