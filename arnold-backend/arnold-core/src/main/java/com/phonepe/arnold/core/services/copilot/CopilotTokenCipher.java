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

package com.phonepe.arnold.core.services.copilot;

import com.phonepe.arnold.core.crypto.TokenCipher;

public class CopilotTokenCipher extends TokenCipher {
    public CopilotTokenCipher(final String encodedKey) {
        super("Copilot", encodedKey);
    }

    @Override
    public String decrypt(final String owner, final String value) {
        try {
            return super.decrypt(owner, value);
        } catch (IllegalStateException failure) {
            throw new UnreadableCredentialException(failure);
        }
    }

    static final class UnreadableCredentialException extends IllegalStateException {
        private UnreadableCredentialException(final Throwable cause) {
            super(cause);
        }
    }
}
