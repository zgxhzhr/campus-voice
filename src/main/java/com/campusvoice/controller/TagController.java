package com.campusvoice.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.campusvoice.entity.FeedbackTag;
import com.campusvoice.mapper.FeedbackTagMapper;
import com.campusvoice.vo.ApiResponse;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.stream.Collectors;

/** 全量分类标签（问题清单 A3）：前端不再写死 1~5 映射 */
@RestController
@RequestMapping("/api/v1/tags")
@RequiredArgsConstructor
public class TagController {
    private final FeedbackTagMapper tagMapper;

    @Data
    public static class TagVO {
        private Integer id;
        private String name;
        private String color;
    }

    @GetMapping
    public ApiResponse<List<TagVO>> list() {
        return ApiResponse.ok(tagMapper.selectList(new LambdaQueryWrapper<FeedbackTag>()
                        .orderByAsc(FeedbackTag::getId))
                .stream().map(t -> {
                    TagVO v = new TagVO();
                    v.setId(t.getId());
                    v.setName(t.getName());
                    v.setColor(t.getColor());
                    return v;
                }).collect(Collectors.toList()));
    }
}
