// Each source is paginated with its own cursor; a shared cursor would skip runs of the sparser source.
// A cursor of `false` marks an exhausted source.
export async function loadRunPages(sources, cursors = sources.map(() => null), { pageSize = 50, maxPages = 1 } = {}) {
  const pages = await Promise.all(sources.map(async (fetchPage, index) => {
    let before = cursors[index];
    const runs = [];
    for (let page = 0; before !== false && page < maxPages; page++) {
      const batch = await fetchPage({ before: before ?? undefined, limit: pageSize });
      runs.push(...batch);
      before = batch.length < pageSize ? false : Math.min(...batch.map((run) => run.createdAt));
    }
    return { runs, before };
  }));
  const nextCursors = pages.map((page) => page.before);
  return {
    runs: pages.flatMap((page) => page.runs).sort((a, b) => b.createdAt - a.createdAt),
    cursors: nextCursors,
    hasMore: nextCursors.some((cursor) => cursor !== false),
  };
}
