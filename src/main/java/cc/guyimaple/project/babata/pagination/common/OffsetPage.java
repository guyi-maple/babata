package cc.guyimaple.project.babata.pagination.common;

import org.springframework.data.domain.PageRequest;

/** 保留游标的精确偏移量，允许调用方额外读取一行判断是否有下一页。 */
public final class OffsetPage extends PageRequest {
    private final int offset;

    public OffsetPage(int limit, int offset) {
        super(offset / limit, limit, org.springframework.data.domain.Sort.unsorted());
        this.offset = offset;
    }

    /** 返回请求中的原始行偏移，避免按页号取整后重复读取上一页。 */
    @Override
    public long getOffset() {
        return offset;
    }
}
