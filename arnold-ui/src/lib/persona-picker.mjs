/*
 * Copyright (c) 2026 Original Author(s), PhonePe Limited
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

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
