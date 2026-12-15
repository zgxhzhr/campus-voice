package com.campusvoice.vo;

import lombok.Data;

/** 代催结果 */
@Data
public class UrgeVO {
    private Long feedbackId;
    private int urgeCount;
    private boolean urged;
}
