export function Pagination({
  page,
  totalPages,
  totalElements,
  onPage,
}: {
  page: number;
  totalPages: number;
  totalElements: number;
  onPage: (page: number) => void;
}) {
  if (totalPages <= 1) {
    return <p className="muted">{totalElements} result{totalElements === 1 ? '' : 's'}</p>;
  }
  return (
    <nav className="pagination" aria-label="Pagination">
      <button type="button" className="btn" onClick={() => onPage(page - 1)} disabled={page <= 0}>
        Previous
      </button>
      <span aria-live="polite">
        Page {page + 1} of {totalPages} ({totalElements} results)
      </span>
      <button type="button" className="btn" onClick={() => onPage(page + 1)} disabled={page + 1 >= totalPages}>
        Next
      </button>
    </nav>
  );
}
