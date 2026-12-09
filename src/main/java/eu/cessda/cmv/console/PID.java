/*
 * Copyright © 2017-2025 CESSDA ERIC (support@cessda.eu)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package eu.cessda.cmv.console;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.EnumSet;
import java.util.Set;

record PID(String agency, String uri, Set<State> state) {
    /**
     * PID states that must all be present for the PID to be valid.
     */
    private static final EnumSet<PID.State> PID_STATES = EnumSet.allOf(PID.State.class);

    enum State {
        AGENCY_PRESENT,
        AGENCY_ALLOWED_VALUE,
        VALID_URI
    }

    @JsonInclude
    boolean isValid() {
        return state.containsAll(PID_STATES);
    }

    @Override
    public String toString() {
        if (state.containsAll(PID_STATES)) {
            return "PID{valid='true'," + "agency='" + agency + '\'' + ", uri='" + uri + '\'' + ", state=" + state + '}';
        } else {
            return "PID{valid='false'," + "agency='" + agency + '\'' + ", uri='" + uri + '\'' + ", state=" + state + '}';
        }
    }
}
