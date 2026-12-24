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

import test from 'node:test';
import assert from 'node:assert/strict';
import { notificationBodyLines } from './notification-body.mjs';

test('replaces the leading change request key and keeps detail lines separate', () => {
  assert.deepEqual(
    notificationBodyLines('gitlab:22362:1\n11 comments posted\n\nTook 2m 5s'),
    ['!1', '11 comments posted', 'Took 2m 5s'],
  );
});

test('leaves bodies without a change request key unchanged', () => {
  assert.deepEqual(notificationBodyLines('Platform group\nNo issues found'), ['Platform group', 'No issues found']);
  assert.deepEqual(notificationBodyLines('Story generation failed: timeout'), ['Story generation failed: timeout']);
  assert.deepEqual(notificationBodyLines(null), []);
});
