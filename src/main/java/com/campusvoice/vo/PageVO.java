package com.campusvoice.vo;

import com.baomidou.mybatisplus.core.metadata.IPage;
import lombok.Data;

import java.util.List;

/**
 * 干净的分页响应 VO，前端约定：{records, total, page, size, pages}。
 * 不直接暴露 MyBatis-Plus IPage（其 current/optimizeCountSql/hitCount 等内部字段对前端无意义）。
 */
@Data
public class PageVO<T> {
    /** 当前页数据 */
    private List<T> records;
    /** 总记录数 */
    private long total;
    /** 当前页码（前端约定字段名 page，对应 IPage.current） */
    private long page;
    /** 每页大小 */
    private long size;
    /** 总页数 */
    private long pages;

    public static <T> PageVO<T> of(IPage<T> p) {
        PageVO<T> vo = new PageVO<>();
        vo.setRecords(p.getRecords());
        vo.setTotal(p.getTotal());
        vo.setPage(p.getCurrent());
        vo.setSize(p.getSize());
        vo.setPages(p.getPages());
        return vo;
    }
}
