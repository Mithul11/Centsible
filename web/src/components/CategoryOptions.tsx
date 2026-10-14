import { useQuery } from '@tanstack/react-query';
import { categoriesApi, queryKeys } from '../api/endpoints';

/** The id of the shared <datalist>; category inputs use `list={CATEGORY_LIST_ID}` for autocomplete. */
export const CATEGORY_LIST_ID = 'category-options';

/**
 * Rendered once in the layout: the user's categories (GET /api/categories) as native autocomplete suggestions.
 * Typing a new category is always allowed. A failed load just means no suggestions.
 */
export function CategoryOptions() {
  const categories = useQuery({ queryKey: queryKeys.categories, queryFn: categoriesApi.list, staleTime: 60_000 });
  return (
    <datalist id={CATEGORY_LIST_ID}>
      {(categories.data?.categories ?? []).map((c) => (
        <option key={c} value={c} />
      ))}
    </datalist>
  );
}
