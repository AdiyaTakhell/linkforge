interface PaginationControlsProps {
  page: number;
  totalPages: number;
  totalElements: number;
  hasPrevious: boolean;
  hasNext: boolean;
  size: number;
  disabled?: boolean;
  onPageChange: (nextPage: number) => void;
  onSizeChange: (nextSize: number) => void;
}

export function PaginationControls({
  page,
  totalPages,
  totalElements,
  hasPrevious,
  hasNext,
  size,
  disabled = false,
  onPageChange,
  onSizeChange,
}: PaginationControlsProps) {
  const displayTotalPages = Math.max(1, totalPages);
  const displayPage = totalPages > 0 ? page + 1 : 1;

  return (
    <div className="pagination-bar">
      <div className="pagination-meta">
        <span>
          Page {displayPage} of {displayTotalPages} ({totalElements.toLocaleString()} total)
        </span>
        <label className="inline-select">
          <span>Rows</span>
          <select
            value={size}
            disabled={disabled}
            onChange={(e) => onSizeChange(Number(e.target.value))}
            aria-label="Rows per page"
          >
            <option value={10}>10</option>
            <option value={20}>20</option>
            <option value={50}>50</option>
          </select>
        </label>
      </div>

      <div className="inline-actions">
        <button
          type="button"
          className="btn-secondary btn-sm"
          disabled={disabled || !hasPrevious}
          onClick={() => onPageChange(Math.max(0, page - 1))}
        >
          Previous
        </button>
        <button
          type="button"
          className="btn-secondary btn-sm"
          disabled={disabled || !hasNext}
          onClick={() => onPageChange(page + 1)}
        >
          Next
        </button>
      </div>
    </div>
  );
}
