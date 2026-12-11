/**
 * Business chip selection. An empty list means "All businesses".
 * Clicking a business adds it, or removes it if it is already selected. Removing the last one, or ending up with
 * every business selected, goes back to All businesses.
 */
export function toggleBusinessSelection(selected: readonly string[], businessId: string, allIds: readonly string[]): string[] {
  if (!allIds.includes(businessId)) {
    return [...selected];
  }
  const current = selected.filter((id) => allIds.includes(id));
  const next = current.includes(businessId) ? current.filter((id) => id !== businessId) : [...current, businessId];
  if (next.length === allIds.length) {
    return [];
  }
  // Keep the businesses in the order they are listed, so the URL is stable.
  return allIds.filter((id) => next.includes(id));
}
