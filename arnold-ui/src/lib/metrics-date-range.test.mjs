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
import { metricDateRange, metricTimestampRange } from './metrics-date-range.mjs';

test('90 days includes the current IST date, starting and ending at IST midnight', () => {
  const dates = metricDateRange('90', Date.parse('2026-11-25T18:30:00Z'));
  assert.deepEqual(dates, { from: '2026-08-29', to: '2026-11-26' });
  assert.deepEqual(metricTimestampRange(dates), {
    from: Date.parse('2026-08-29T00:00:00+05:30'),
    to: Date.parse('2026-11-27T00:00:00+05:30'),
  });
});
