package com.campusvoice.dto;

import lombok.Data;
import java.util.List;

/** 合并相似意见请求 */
@Data
public class MergeRequest {
    private List<Long> sourceIds;
}
