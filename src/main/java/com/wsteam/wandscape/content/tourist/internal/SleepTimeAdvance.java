package com.wsteam.wandscape.content.tourist.internal;

/** 记录一次睡眠事件前的世界时钟，在 tick 结束后只结算实际向前调整的部分。 */
final class SleepTimeAdvance {
    private Long before;

    void capture(long clock) {
        // 同一 tick 的首个事件之前才是完整起点；重复通知不能丢失已发生的跳时。
        if (before == null) before = clock;
    }

    long consume(long clock) {
        Long start = before;
        before = null;
        return start != null && clock > start ? clock - start : 0;
    }
}
