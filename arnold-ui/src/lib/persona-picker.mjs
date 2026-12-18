export function previewForTarget(current, previous, targetId) {
  return current ?? (previous?.targetId === targetId ? previous?.selection : null) ?? null;
}

export function subscribedPassCounts(selection) {
  const counts = new Map();
  for (const pass of selection?.passes || []) {
    for (const reviewer of pass.reviewers) {
      if (reviewer.sources.some(source => source !== 'manual')) {
        counts.set(reviewer.id, (counts.get(reviewer.id) || 0) + 1);
      }
    }
  }
  return counts;
}
