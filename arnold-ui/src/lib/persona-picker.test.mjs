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

import assert from 'node:assert/strict';
import test from 'node:test';
import { previewForTarget, subscribedPassCounts } from './persona-picker.mjs';

test('configure can render before its first preview and never shows another target’s preview', () => {
  const selection = { passes: [], violations: [] };
  const previous = { targetId: 'mr1', selection };
  assert.equal(previewForTarget(undefined, null, 'mr1'), null);
  assert.equal(previewForTarget(undefined, previous, 'mr2'), null);
  assert.equal(previewForTarget(undefined, previous, 'mr1'), selection);
});

test('identifies subscriptions by pass, not by manual picks or number of matching sources', () => {
  const pick = { id: 'api', sources: ['manual'] };
  const shared = { id: 'security', sources: ['personal', 'namespace: team'], excluded: true };
  const counts = subscribedPassCounts({ passes: [
    { reviewers: [shared, pick, { id: 'member-only', sources: ['manual', 'project: repo'] }] },
    { reviewers: [shared, pick, { id: 'member-only', sources: ['manual'] }] },
  ] });
  assert.deepEqual([...counts], [['security', 2], ['member-only', 1]]);
});
