package com.epsoft.metrics;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 分位数的边界用例。
 * 口径要求：与 baseline-kit 的 Python 实现逐位一致，否则两边算同一批数据会得到两个数。
 */
class StatsTest {

    @Test
    void emptySampleReturnsNullsNotZero() {
        Model.Stats s = Stats.of(List.of());
        assertEquals(0, s.count());
        assertNull(s.p50(), "空样本的 p50 必须是 null，不能是 0");
        assertNull(s.p90());
        assertNull(s.max());
    }

    @Test
    void singleValueIsItsOwnPercentile() {
        Model.Stats s = Stats.of(List.of(3600L));
        assertEquals(1, s.count());
        assertEquals(3600.0, s.p50());
        assertEquals(3600.0, s.p90());
        assertEquals(3600.0, s.max());
    }

    @Test
    void twoValuesInterpolate() {
        // n=2 时 p50 落在两值中点，p90 靠近较大值
        Model.Stats s = Stats.of(List.of(2L, 10L));
        assertEquals(6.0, s.p50(), 0.001);
        assertEquals(9.2, s.p90(), 0.001);
    }

    @Test
    void twelveValuesMatchPythonReference() {
        // 2..13 小时，与 baseline_kit 自检同一组数：p50=7.5, p90=11.9
        List<Long> seconds = java.util.stream.LongStream.rangeClosed(2, 13)
                .map(h -> h * 3600).boxed().toList();
        Model.Stats s = Stats.of(seconds);
        assertEquals(7.5 * 3600, s.p50(), 0.5);
        assertEquals(11.9 * 3600, s.p90(), 0.5);
        assertEquals(13.0 * 3600, s.max(), 0.5);
    }

    @Test
    void unsortedInputIsSortedBeforePercentile() {
        Model.Stats a = Stats.of(List.of(13L, 2L, 7L, 10L));
        Model.Stats b = Stats.of(List.of(2L, 7L, 10L, 13L));
        assertEquals(b.p50(), a.p50(), "输入顺序不应影响结果");
        assertEquals(b.p90(), a.p90());
    }
}
