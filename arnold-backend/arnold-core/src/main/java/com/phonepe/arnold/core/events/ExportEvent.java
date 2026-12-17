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

package com.phonepe.arnold.core.events;

import java.util.Map;

/** An explicitly exportable event; payload fields must be safe to send outside Arnold. */
public record ExportEvent(String id, long occurredAt, String type, String schemaVersion,
                          Map<String, ?> data) implements ArnoldSignal {
    public ExportEvent {
        if (id == null || id.isBlank() || type == null || type.isBlank()
                || schemaVersion == null || schemaVersion.isBlank() || occurredAt <= 0) {
            throw new IllegalArgumentException("Expected event id, timestamp, type and schema version");
        }
        data = Map.copyOf(data);
    }
}
