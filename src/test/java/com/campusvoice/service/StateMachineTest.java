package com.campusvoice.service;

import com.campusvoice.constant.FeedbackStatus;
import com.campusvoice.exception.BizException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** v1.2 状态机：移除驳回，新增撤销发布进入公示期 PUBLICITY */
class StateMachineTest {

    private final StateMachine sm = new StateMachine();

    @Test
    void rejectTransitionIsRemoved() {
        for (String from : new String[]{"PENDING", "HANDLING", "REPLIED", "CLOSED", "PUBLICITY"}) {
            assertFalse(sm.canTransition(from, FeedbackStatus.REJECTED.name()), from + " -> REJECTED 应禁止");
        }
    }

    @Test
    void revokePublishedEntersPublicityAndPublicityCanFinish() {
        for (String from : new String[]{"PENDING", "HANDLING", "REPLIED", "CLOSED"}) {
            assertTrue(sm.canTransition(from, FeedbackStatus.PUBLICITY.name()), from + " -> PUBLICITY");
        }
        assertTrue(sm.canTransition("PUBLICITY", "CLOSED"));
        assertTrue(sm.canTransition("PUBLICITY", "PENDING"));
        assertFalse(sm.canTransition("MERGED", "PUBLICITY"));
        assertFalse(sm.canTransition("PUBLICITY", "REPLIED"));
        assertThrows(BizException.class, () -> sm.assertTransition("PENDING", "REJECTED"));
    }
}
