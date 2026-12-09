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

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import java.io.IOException;
import java.util.Map;

class CSVWriter {

    public static final CSVFormat INDIVIDUAL_REPORT = CSVFormat.EXCEL.builder().setHeader("Line Number", "Column Number", "Message").get();
    public static final CSVFormat OVERALL_REPORT = CSVFormat.EXCEL.builder().setHeader("Record", "Schema Violations", "Constraint Violations", "Invalid PIDs").get();

    private CSVWriter() {
    }

    @SuppressWarnings("resource") // appendable closed by calling method
    static void writeReport(Map<String, ValidationResults> validationResults, Appendable out) throws IOException {
        appendBOM(out);

        var overallPrinter = OVERALL_REPORT.print(out);

        // Summary
        for (Map.Entry<String, ValidationResults> entry : validationResults.entrySet()) {
            var validatedFile = entry.getKey();
            var validationResult = entry.getValue();

            var schemaViolations = validationResult.schemaViolations();
            var constraintViolations = validationResult.report().getConstraintViolations();
            var invalidPIDs = validationResult.pidValidationResult().invalidPIDs();

            if (!schemaViolations.isEmpty()
                    || !constraintViolations.isEmpty()
                    || !invalidPIDs.isEmpty()
            ) {
                // Write the results for each file. No entry is written if the list is empty.
                overallPrinter.printRecord(
                        validatedFile,
                        schemaViolations.isEmpty() ? null : schemaViolations,
                        constraintViolations.isEmpty() ? null : constraintViolations,
                        invalidPIDs.isEmpty() ? null : invalidPIDs
                );
            }
        }
    }

    @SuppressWarnings("resource") // appendable closed by calling method
    static void writeIndividual(ValidationResults validationResults, Appendable out) throws IOException {

        // CSV printer, instanced as required
        CSVPrinter printer = null;

        // Schema
        var s = validationResults.schemaViolations();
        if (!s.isEmpty()) {
            appendBOM(out);
            printer = INDIVIDUAL_REPORT.print(out);
            for (var si : s) {
                printer.printRecord(si.getLineNumber(), si.getColumnNumber(), si.getMessage());
            }
        }

        // Profile
        var p = validationResults.report().getConstraintViolations();
        if (!p.isEmpty()) {
            if (printer == null) {
                appendBOM(out);
                printer = INDIVIDUAL_REPORT.print(out);
            }
            for (var pi : p) {
                var location = pi.getLocationInfo();
                if (location != null) {
                    printer.printRecord(location.getLineNumber(), location.getColumnNumber(), pi.getMessage());
                } else {
                    printer.printRecord(null, null, pi.getMessage());
                }
            }
        }
    }

    private static void appendBOM(Appendable out) throws IOException {
        // Applications such as Excel don't interpret CSVs as UTF-8 unless a byte order mark is present
        out.append('\uFEFF');
    }
}
