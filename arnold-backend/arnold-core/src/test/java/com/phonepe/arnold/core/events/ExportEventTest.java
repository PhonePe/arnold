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

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExportEventTest {

    @Test
    void testConstructor_shouldCopyData_whenSourceMapChanges() {
        final var data = new HashMap<String, Object>(Map.of("runId", "run-1"));
        final var event = new ExportEvent("id-1", 1L, "arnold.analysis.completed", "v1", data);
        data.put("runId", "changed");

        assertEquals(Map.of("runId", "run-1"), event.data());
    }

    @Test
    void testConstructor_shouldReject_whenRequiredFieldsAreMissing() {
        assertThrows(IllegalArgumentException.class, () -> new ExportEvent(" ", 1L, "type", "v1", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new ExportEvent("id", 0L, "type", "v1", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new ExportEvent("id", 1L, null, "v1", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new ExportEvent("id", 1L, "type", "", Map.of()));
    }
}
