import { useEffect, useState } from "react";
import { ChevronLeft, ChevronRight, RefreshCw, Search, X } from "lucide-react";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "./ui/select";

export type PageSizeOption = 20 | 50 | 100;

type TablePagerProps = {
  keyword: string;
  onKeywordChange: (value: string) => void;
  offset: number;
  total: number;
  pageSize: PageSizeOption;
  onOffsetChange: (value: number) => void;
  onPageSizeChange: (value: PageSizeOption) => void;
  onRefresh?: () => void;
  refreshing?: boolean;
  disabled?: boolean;
  placeholder: string;
  className?: string;
};

const PAGE_SIZE_OPTIONS: PageSizeOption[] = [20, 50, 100];

type PagerSearchProps = Pick<TablePagerProps,
  "keyword" | "onKeywordChange" | "onOffsetChange" | "disabled" | "placeholder">;

/** 搜索框：回车或点击图标后提交，并回到第一页。 */
export function PagerSearch({ keyword, onKeywordChange, onOffsetChange, disabled = false, placeholder }: PagerSearchProps) {
  const [draftKeyword, setDraftKeyword] = useState(keyword);

  useEffect(() => {
    setDraftKeyword(keyword);
  }, [keyword]);

  function submitSearch() {
    onKeywordChange(draftKeyword.trim());
    onOffsetChange(0);
  }

  function clearSearch() {
    setDraftKeyword("");
    onKeywordChange("");
    onOffsetChange(0);
  }

  return (
    <label className="pager-search">
      <input
        value={draftKeyword}
        onChange={(event) => setDraftKeyword(event.target.value)}
        onKeyDown={(event) => {
          if (event.key === "Enter") {
            event.preventDefault();
            submitSearch();
          }
        }}
        placeholder={placeholder}
        disabled={disabled}
      />
      {draftKeyword ? (
        <button
          type="button"
          className="pager-search-clear"
          onClick={clearSearch}
          disabled={disabled}
          title="清空搜索"
          aria-label="清空搜索"
        >
          <X size={13} aria-hidden="true" />
        </button>
      ) : null}
      <button
        type="button"
        className="pager-search-submit"
        onClick={submitSearch}
        disabled={disabled}
        title="搜索"
        aria-label="搜索"
      >
        <Search size={13} aria-hidden="true" />
      </button>
    </label>
  );
}

type PagerControlsProps = Omit<TablePagerProps, "keyword" | "onKeywordChange" | "placeholder" | "className">;

/** 总数、翻页和每页条数；传入 onRefresh 时附带刷新按钮。 */
export function PagerControls({
  offset,
  total,
  pageSize,
  onOffsetChange,
  onPageSizeChange,
  onRefresh,
  refreshing = false,
  disabled = false
}: PagerControlsProps) {
  const pageCount = Math.max(1, Math.ceil(total / pageSize));
  const currentPage = total === 0 ? 1 : Math.floor(offset / pageSize) + 1;
  const canPrev = offset > 0;
  const canNext = offset + pageSize < total;

  /** 页大小变化时必须重置到第一页，避免旧 offset 落到新分页边界之外。 */
  function handlePageSizeChange(value: string) {
    onPageSizeChange(Number(value) as PageSizeOption);
    onOffsetChange(0);
  }

  return (
    <div className="table-pager-controls" aria-label="分页">
      <span className="pager-total">{total} 条记录</span>
      <div className="pager-stepper">
        <button
          type="button"
          className="pager-icon-button"
          onClick={() => onOffsetChange(Math.max(0, offset - pageSize))}
          disabled={disabled || !canPrev}
          title="上一页"
          aria-label="上一页"
        >
          <ChevronLeft size={14} aria-hidden="true" />
        </button>
        <span className="pager-page mono">
          {currentPage}/{pageCount}
        </span>
        <button
          type="button"
          className="pager-icon-button"
          onClick={() => onOffsetChange(offset + pageSize)}
          disabled={disabled || !canNext}
          title="下一页"
          aria-label="下一页"
        >
          <ChevronRight size={14} aria-hidden="true" />
        </button>
      </div>
      <Select value={String(pageSize)} onValueChange={handlePageSizeChange} disabled={disabled}>
        <SelectTrigger className="pager-size-select" aria-label="每页条数">
          <SelectValue />
        </SelectTrigger>
        <SelectContent>
          {PAGE_SIZE_OPTIONS.map((option) => (
            <SelectItem key={option} value={String(option)}>
              {option}条/页
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
      {onRefresh ? (
        <button
          type="button"
          className={`pager-refresh ${refreshing ? "is-loading" : ""}`.trim()}
          onClick={onRefresh}
          disabled={disabled || refreshing}
          title={refreshing ? "刷新中" : "刷新"}
          aria-label={refreshing ? "刷新中" : "刷新"}
          aria-busy={refreshing}
        >
          <RefreshCw size={14} aria-hidden="true" />
        </button>
      ) : null}
    </div>
  );
}

/** 后台表格通用分页条：左侧搜索，右侧翻页。 */
export function TablePager({ keyword, onKeywordChange, placeholder, className = "", ...controls }: TablePagerProps) {
  return (
    <div className={`table-pager ${className}`.trim()}>
      <div className="table-pager-filters">
        <PagerSearch
          keyword={keyword}
          onKeywordChange={onKeywordChange}
          onOffsetChange={controls.onOffsetChange}
          disabled={controls.disabled}
          placeholder={placeholder}
        />
      </div>
      <PagerControls {...controls} />
    </div>
  );
}
