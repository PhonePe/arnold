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

const CHANGE_REQUEST_KEY = /^[a-z]+:[^:\s]+:(\d+)$/i;

// Analysis bodies start with the raw "provider:repositoryId:iid" key; show it as "!iid" for people.
export function notificationBodyLines(body) {
  const lines = (body || '').split('\n').map((line) => line.trim()).filter(Boolean);
  const key = lines[0]?.match(CHANGE_REQUEST_KEY);
  if (key) lines[0] = `!${key[1]}`;
  return lines;
}
