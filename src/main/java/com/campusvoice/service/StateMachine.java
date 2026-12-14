package com.campusvoice.service;

import com.campusvoice.constant.FeedbackStatus;
import com.campusvoice.exception.BizException;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/**
 * 意见状态机（BRD §三 / DDD §六）：唯一合法流转表，管理员所有状态变更都走这里校验。
 * 表结构：当前状态 -> (目标状态 -> 是否允许)
 */
@Component
public class StateMachine {
    private static final Map<FeedbackStatus, Set<FeedbackStatus>> ALLOWED = Map.of(
            FeedbackStatus.PENDING,   Set.of(FeedbackStatus.HANDLING, FeedbackStatus.REJECTED),
            FeedbackStatus.HANDLING,  Set.of(FeedbackStatus.REPLIED, FeedbackStatus.PENDING),
            FeedbackStatus.REPLIED,   Set.of(FeedbackStatus.CLOSED, FeedbackStatus.HANDLING),
            FeedbackStatus.CLOSED,    Set.of(FeedbackStatus.PENDING),
            FeedbackStatus.REJECTED,  Set.of(FeedbackStatus.PENDING),
            FeedbackStatus.MERGED,    Set.of()
    );

    /** 校验流转合法性，不合法抛 400 */
    public void assertTransition(String from, String to) {
        FeedbackStatus f, t;
        try {
            f = FeedbackStatus.valueOf(from);
            t = FeedbackStatus.valueOf(to);
        } catch (IllegalArgumentException e) {
            throw new BizException("未知的状态值");
        }
        Set<FeedbackStatus> allowed = ALLOWED.getOrDefault(f, Set.of());
        if (!allowed.contains(t)) {
            throw new BizException("非法状态流转: " + from + " -> " + to);
        }
    }

    public boolean canTransition(String from, String to) {
        try { assertTransition(from, to); return true; }
        catch (BizException e) { return false; }
    }
}
