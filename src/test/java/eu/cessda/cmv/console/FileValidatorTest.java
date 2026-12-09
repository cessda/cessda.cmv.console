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

import eu.cessda.cmv.core.NotDocumentException;
import eu.cessda.cmv.core.ValidationGateName;
import eu.cessda.cmv.core.mediatype.validationreport.ValidationReport;
import org.junit.jupiter.api.Test;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FileValidatorTest {

    @Test
    void shouldValidateDocuments() throws IOException, SAXException, URISyntaxException, NotDocumentException {
        var validator = new FileValidator();

        var resultsMap = new HashMap<Path, ValidationResults>();
        var ddi25Documents = Path.of(Objects.requireNonNull(this.getClass().getResource("/ddi_2_5")).toURI());
        try (var directoryStream = Files.newDirectoryStream(ddi25Documents, Validator::xmlPathFilter)) {
            for (var document : directoryStream) {
                var validationResultsEntry = validator.validateDocuments(
                    document,
                    Objects.requireNonNull(this.getClass().getResource("/profiles/cdc-ddi2.5.xml")).toURI(),
                    ValidationGateName.BASIC
                );
                resultsMap.put(document, validationResultsEntry);
            }
        }

        // Assert that the correct amount of documents were validated.
        assertEquals(4, resultsMap.size());

        // Assert that there is one result with either constraint or schema validation errors.
        assertThat(resultsMap.values()).map(ValidationResults::schemaViolations).isNotEmpty();
        assertThat(resultsMap.values()).map(ValidationResults::report).map(ValidationReport::getConstraintViolations).isNotEmpty();
    }

    @Test
    void shouldSkipCMVWhenProfileIsNotProvided() throws IOException, SAXException, URISyntaxException, NotDocumentException {
        var validator = new FileValidator();

        var resultsMap = new HashMap<Path, ValidationResults>();
        var ddi25Documents = Path.of(Objects.requireNonNull(this.getClass().getResource("/ddi_2_5")).toURI());
        try (var directoryStream = Files.newDirectoryStream(ddi25Documents, Validator::xmlPathFilter)) {
            for (var document : directoryStream) {
                var validationResultsEntry = validator.validateDocuments(
                    document,
                    null,
                    null
                );
                resultsMap.put(document, validationResultsEntry);
            }
        }

        // Assert that the correct amount of documents were validated.
        assertEquals(4, resultsMap.size());

        // Assert that only schema violations are present
        assertThat(resultsMap.values()).map(ValidationResults::schemaViolations).anyMatch(schemaViolations -> !schemaViolations.isEmpty());
        assertThat(resultsMap.values()).map(ValidationResults::report).map(ValidationReport::getConstraintViolations).allMatch(List::isEmpty);
    }

    @Test
    void shouldThrowOnInvalidXML() throws URISyntaxException, SAXException {
        var validator = new FileValidator();

        var invalidDocument = Path.of(Objects.requireNonNull(this.getClass().getResource("/malformed.xml")).toURI());
        assertThrows(SAXException.class, () -> validator.validateDocuments(
            invalidDocument,
            Objects.requireNonNull(this.getClass().getResource("/profiles/cdc-ddi2.5.xml")).toURI(),
            ValidationGateName.BASIC)
        );
    }

    @Test
    void shouldIgnoreDeletedRecords() throws SAXException, IOException, NotDocumentException, URISyntaxException {
        var validator = new FileValidator();

        var document = Path.of(Objects.requireNonNull(this.getClass().getResource("/oai-pmh/deleted.xml")).toURI());
        var validationResultsEntry = validator.validateDocuments(
            document,
            null,
            null
        );

        assertThat(validationResultsEntry.state()).isEqualTo(State.SKIP);
    }
}
