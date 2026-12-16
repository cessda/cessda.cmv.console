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
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xml.sax.SAXException;

import javax.xml.xpath.XPathExpressionException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.channels.Channels;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static eu.cessda.cmv.console.ValidationResults.EMPTY_VALIDATION_REPORT;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.apache.commons.io.FilenameUtils.removeExtension;

class FileValidator {

    private static final Logger log = LoggerFactory.getLogger(FileValidator.class);

    private static final int MAX_FILE_SIZE_MB = 50;

    private final PIDValidator pidValidator;
    private final ProfileValidator profileValidator;
    private final SchemaValidator schemaValidator;

    FileValidator() throws SAXException {
        this.pidValidator = new PIDValidator();
        this.profileValidator = new ProfileValidator();
        this.schemaValidator = new SchemaValidator();
    }

    /**
     * Validate the given document using the specified profile and validation gate.
     *
     * @param documentPath   the document to validate.
     * @param profile        the profile to validate with.
     * @param validationGate the {@link ValidationGateName} to use.
     * @return a {@link Map.Entry} with the key set to the file name, and the value set to the validation results.
     * @throws RuntimeException if an error occurs during the validation.
     * @throws SAXException     if a parsing error occurs when parsing and validating the document.
     * @throws IOException      if an IO error occurred.
     */
    ValidationResults validateDocuments(
            Path documentPath, URI profile, ValidationGateName validationGate
    ) throws IOException, SAXException, NotDocumentException {

        // Derive the record identifier from the file name
        var recordIdentifier = URLDecoder.decode(removeExtension(documentPath.getFileName().toString()), UTF_8);

        State validationState = State.VALID;

        ByteArrayInputStream buffer;

        // Read the file into a buffer
        try (var channel = Files.newByteChannel(documentPath)) {
            long fileSize = channel.size();
            if (fileSize > MAX_FILE_SIZE_MB * (1000 * 1000)) { // 50 MB
                throw new IOException("File size " + (fileSize / (1000 * 1000)) + " MB is greater than " + MAX_FILE_SIZE_MB + " MB");
            }
            var inputStream = Channels.newInputStream(channel);
            buffer = new ByteArrayInputStream(IOUtils.toByteArray(inputStream, fileSize));
        }

        // Validate against XML schema, parse to DOM document
        log.debug("Validating {} against XML schema", documentPath);
        var schemaValidatorResult = schemaValidator.getSchemaViolations(buffer);

        // Reset the buffer
        buffer.reset();

        // Extract the request URL from the document
        var requestURL = XMLUtils.extractURL(schemaValidatorResult.document());

        // Determine if this is a deleted record, skip if so
        if (XMLUtils.isDeletedRecord(schemaValidatorResult.document())) {
            return new ValidationResults(State.SKIP, requestURL);
        }

        // Discover DDI version
        var ddiVersion = XMLUtils.discoverDDIVersion(schemaValidatorResult.document());

        // Validate persistent identifiers
        PIDValidationResult pidValidationResult = null;
        if (ddiVersion != null) {
            try {
                pidValidationResult = pidValidator.validatePIDs(schemaValidatorResult.document(), ddiVersion);
            } catch (XPathExpressionException e) {
                log.error("PID validation of {} failed: {}", documentPath, e.toString());
            }
        }

        // Validate against CMV profile
        final ValidationReport validationReport;
        if (validationGate != null && profile != null) {
            log.debug("Validating {} against CMV profile {}", documentPath, profile);
            validationReport = profileValidator.validateAgainstProfile(buffer, profile, validationGate);
            if (!validationReport.getConstraintViolations().isEmpty()) {
                validationState = State.INVALID;
            }
        } else {
            log.debug("CMV profile validation disabled for {}", documentPath);
            validationReport = EMPTY_VALIDATION_REPORT;
        }

        return new ValidationResults(
                recordIdentifier,
                validationState,
                requestURL,
                schemaValidatorResult.schemaViolations(),
                pidValidationResult,
                validationReport
        );
    }
}
