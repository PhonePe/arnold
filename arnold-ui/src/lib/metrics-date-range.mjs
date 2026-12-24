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

const DAY_MS = 24 * 60 * 60 * 1000;
const IST_OFFSET_MS = 330 * 60 * 1000;
const toDateInput = (millis) => new Date(millis + IST_OFFSET_MS).toISOString().slice(0, 10);
const istMidnight = (date) => Date.parse(`${date}T00:00:00+05:30`);

export function metricDateRange(days, now = Date.now()) {
  return { from: toDateInput(now - (Number(days) - 1) * DAY_MS), to: toDateInput(now) };
}

export function metricTimestampRange({ from, to }) {
  return { from: istMidnight(from), to: istMidnight(to) + DAY_MS };
}
