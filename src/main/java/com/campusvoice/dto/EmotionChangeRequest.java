package com.campusvoice.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 修改情绪请求 */
@Data
public class EmotionChangeRequest {
    @NotBlank private String emotion;
}
