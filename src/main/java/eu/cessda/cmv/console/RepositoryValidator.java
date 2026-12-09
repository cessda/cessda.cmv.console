package eu.cessda.cmv.console;

import eu.cessda.cmv.core.NotDocumentException;
import eu.cessda.cmv.core.ValidationGateName;
import eu.cessda.cmv.core.mediatype.validationreport.ValidationReport;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.io.IOUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import javax.xml.xpath.XPathExpressionException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.channels.Channels;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static eu.cessda.cmv.console.ValidationResults.EMPTY_VALIDATION_REPORT;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static org.apache.commons.io.FilenameUtils.removeExtension;

class RepositoryValidator {

    private static final Logger log = LoggerFactory.getLogger(RepositoryValidator.class);

    private static final String RECORDS_DELETED_LOG_TEMPLATE = "{}: {} orphaned records deleted";
    private static final String OAI_RECORD = "oai_record";

    private static final int MAX_FILE_SIZE_MB = 50;

    private final Configuration configuration;
    private final Repository repository;
    private final Path repositoryPath;
    private final ObjectMapper objectMapper;

    private final PIDValidator pidValidator;
    private final ProfileValidator profileValidator;
    private final SchemaValidator schemaValidator;

    /**
     * Total records (both valid and invalid).
     */
    private final AtomicInteger recordCounter = new AtomicInteger();
    /**
     *  Total invalid records.
     */
    private final AtomicInteger invalidRecordsCounter = new AtomicInteger();

    private final Path reportDirectory;

    public RepositoryValidator(
            Configuration configuration,
            Repository repository,
            Path repositoryPath,
            ObjectMapper objectMapper,
            PIDValidator pidValidator,
            ProfileValidator profileValidator,
            SchemaValidator schemaValidator
    ) throws IOException {
        this.configuration = configuration;
        this.repository = repository;
        this.repositoryPath = repositoryPath;
        this.objectMapper = objectMapper;
        this.pidValidator = pidValidator;
        this.profileValidator = profileValidator;
        this.schemaValidator = schemaValidator;

        var baseReportDirectory = configuration.reportDirectory();
        if (baseReportDirectory != null) {
            this.reportDirectory = baseReportDirectory.resolve(repository.code());
            Files.createDirectories(reportDirectory);
        } else {
            reportDirectory = null;
        }
    }

    /**
     * Validate the repository.
     */
    void validate() {
        log.info("{}: Performing validation.", repository.code());

        // Create a stream of all XML files in the repository directory
        try (var sourceFilesStream = Files.newDirectoryStream(repositoryPath, Validator::xmlPathFilter)) {

            // Each validation is scheduled to run asynchronously whilst files are being discovered.
            var mdc = MDC.getCopyOfContextMap();
            var futures = new ArrayList<CompletableFuture<Map.Entry<String, ValidationResults>>>();
            for (Path path : sourceFilesStream) {
                var reportFuture = CompletableFuture.supplyAsync(() -> {
                        // Configure the MDC context
                        MDC.setContextMap(mdc);
                        return validateFile(path);
                    }
                ).exceptionally(e -> {
                    log.error("{}: Validation of {} failed", repository.code(), path, e);
                    return null;
                });
                futures.add(reportFuture);
            }

            // Write summary CSV
            if (configuration.reportDirectory() != null) {
                var validationResults = new HashMap<String, ValidationResults>();
                for (var future : futures) {
                    var resultsEntry = future.join();
                    if (resultsEntry != null) {
                        validationResults.put(resultsEntry.getKey(), resultsEntry.getValue());
                    }
                }

                var overallReportPath = configuration.reportDirectory()
                        .resolve(repository.code() + " overall report.csv");
                try (var writer = Files.newBufferedWriter(overallReportPath, CREATE, TRUNCATE_EXISTING)) {
                    CSVWriter.writeReport(validationResults, writer);
                }
            }

            if (configuration.destinationDirectory() != null) {
                // Get a HashSet of copied files
                var copiedFiles = new HashSet<Path>();
//                    TODO fix
//                    if (file != null) {
//                        copiedFiles.add(file.documentPath().getFileName());
//                    }


                // Clean up files in the destination directory.
                deleteOrphanedRecords(copiedFiles);
            } else {
                // Join all the futures and wait for their completion
                CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
            }


            log.atInfo()
                    .addKeyValue("profile_name", repository.profile())
                    .addKeyValue("validated_records", recordCounter)
                    .addKeyValue("invalid_records", invalidRecordsCounter)
                    .log("{}: {}: Validated {} records, {} invalid",
                            repository.code(), repository.profile(), recordCounter, invalidRecordsCounter
                    );
        } catch (DirectoryIteratorException | IOException | ProfileLoadFailedException e) {
            log.error("Failed to validate {}: {}", repository.code(), e.toString());
        }
    }

    /**
     * Validate a document.
     *
     * @param file the document.
     * @return the document path if the document should be copied, or {@code null} if not.
     */
    private Map.Entry<String, ValidationResults> validateFile(Path file) {

        // Derive the record identifier from the file name
        var recordIdentifier = URLDecoder.decode(removeExtension(file.getFileName().toString()), UTF_8);

        // Validate the file
        try (var _ = MDC.putCloseable(OAI_RECORD, recordIdentifier)) {
            // Validate the document
            var report = validateDocuments(file, repository.profile(), repository.validationGate());

            if (report.state() == State.SKIP) {
                return null;
            }

            // Report any errors
            var constraintViolations = report.report().getConstraintViolations();
            var schemaViolations = report.schemaViolations();
            var pidValidationResult = report.pidValidationResult();

            if (!schemaViolations.isEmpty()
                    || !constraintViolations.isEmpty()
                    || (pidValidationResult != null && !pidValidationResult.valid())
            ) {
                // Derive the identifier from the file name
                reportViolations(repository, recordIdentifier, report);
            }

            // Only constraint violations block copying
            if (report.state() == State.VALID) {
                if (configuration.destinationDirectory() != null) {
                    copyToDestination(file);
                }
            } else if (report.state() == State.INVALID) {
                invalidRecordsCounter.incrementAndGet();
            }

            return Map.entry(recordIdentifier, report);
        } catch (NotDocumentException | SAXException | IOException | IllegalStateException e) {
            // Handle invalid DDI document
            log.warn("{}: Validation of {} failed: {}", repository.code(), file, e.toString());

            // Increment counters
            invalidRecordsCounter.incrementAndGet();
        } finally {
            recordCounter.incrementAndGet();
        }

        // Either invalid, deleted, or an error occurred
        return null;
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
                validationState,
                requestURL,
                schemaValidatorResult.schemaViolations(),
                pidValidationResult,
                validationReport
        );
    }

    /**
     * Log schema and constraint violations.
     *
     * @param repo             the repository.
     * @param recordIdentifier the OAI-PMH record identifier.
     * @param report           the validation report.
     */
    private void reportViolations(Repository repo, String recordIdentifier, ValidationResults report) {
        try {
            String cdcIdentifier;

            var repoURL = report.documentURL();
            if (repoURL == null) {
                repoURL = repo.url();
            }

            if (repoURL != null) {
                var cdcIdentifierString = repoURL + "-" + recordIdentifier;
                cdcIdentifier = DigestUtils.sha256Hex(cdcIdentifierString.getBytes(UTF_8));
            } else {
                cdcIdentifier = null;
            }

            // PID results
            boolean validPIDs = false;
            List<String> validPIDURIs = Collections.emptyList();
            List<String> validPIDAgency = Collections.emptyList();
            List<String> invalidPIDAgency = Collections.emptyList();
            List<String> invalidPIDURIs = Collections.emptyList();
            List<String> invalidPIDState = Collections.emptyList();

            if (report.pidValidationResult() != null) {
                validPIDs = report.pidValidationResult().valid();

                // Persistent identifier report
                validPIDURIs = new ArrayList<>();
                validPIDAgency = new ArrayList<>();
                for (var validPID : report.pidValidationResult().validPIDs()) {
                    validPIDAgency.add(validPID.agency());
                    validPIDURIs.add(validPID.uri());
                }

                invalidPIDAgency = new ArrayList<>();
                invalidPIDURIs = new ArrayList<>();
                invalidPIDState = new ArrayList<>();
                for (var invalidPID : report.pidValidationResult().invalidPIDs()) {
                    invalidPIDAgency.add(invalidPID.agency());
                    invalidPIDURIs.add(invalidPID.uri());
                    invalidPIDState.add(invalidPID.state().toString());
                }
            }

            // XSD schema violations
            var schemaViolations = report.schemaViolations();
            final String schemaViolationsString;
            if (!schemaViolations.isEmpty()) {
                schemaViolationsString = objectMapper.writeValueAsString(schemaViolations.stream().map(SAXParseException::toString).toList());
            } else {
                schemaViolationsString = null;
            }

            // CMV constraint violations
            var constraintViolations = report.report().getConstraintViolations();
            final String constraintViolationsString;
            if (!constraintViolations.isEmpty()) {
                constraintViolationsString = objectMapper.writeValueAsString(constraintViolations);
            } else {
                constraintViolationsString = null;
            }

            // Write CSVs if constraint violations or schema violations are present
            if (!report.report().getConstraintViolations().isEmpty() || !report.schemaViolations().isEmpty()) {
                var fileName = URLEncoder.encode(recordIdentifier, UTF_8);
                var recordIdentifierPath = Validator.convertStringToPath(fileName + ".csv");
                try (var writer = Files.newBufferedWriter(reportDirectory.resolve(recordIdentifierPath), CREATE, TRUNCATE_EXISTING)) {
                    CSVWriter.writeIndividual(report, writer);
                }
            }

            log.atDebug()
                    .addKeyValue("profile_name", repo.profile())
                    .addKeyValue("validation_gate", repo.validationGate())
                    .addKeyValue("schema_violations", schemaViolationsString)
                    .addKeyValue("validation_results", constraintViolationsString)
                    .addKeyValue("valid_pid_agency", validPIDAgency)
                    .addKeyValue("valid_pid_uri", validPIDURIs)
                    .addKeyValue("invalid_pid_agency", invalidPIDAgency)
                    .addKeyValue("invalid_pid_uri", invalidPIDURIs)
                    .addKeyValue("invalid_pid_state", invalidPIDState)
                    .addKeyValue("cdc_identifier", cdcIdentifier)
                    .log("{}: {}\n{} schema violations\n{} profile violations\nValid PIDs: {}.",
                            repo.code(), recordIdentifier, schemaViolations.size(), constraintViolations.size(), validPIDs
                    );
        } catch (IOException | JacksonException e) {
            log.error("{}: Failed to write violation reports for {}.", repo.code(), recordIdentifier, e);
        }
    }

    /**
     * Delete orphaned records from the destination directory.
     *
     * @param records a {@link HashSet} of record paths that passed validation.
     */
    @SuppressWarnings({"java:S1141", "java:S2629"})
    private void deleteOrphanedRecords(HashSet<Path> records) {
        // Derive the destination path of this repository from the repository source path
        Path destinationPath = getDestinationPath(repositoryPath);

        int filesDeleted = 0;

        DirectoryStream<Path> directoryStream;
        try {
            directoryStream = Files.newDirectoryStream(destinationPath, Validator::xmlPathFilter);
        } catch (NoSuchFileException _) {
            // Handle the case where the directory cannot be found separately from when individual files cannot be found
            log.debug("{}: Destination directory \"{}\" not found", repository.code(), destinationPath);
            return;
        } catch (IOException e) {
            logCleanupFailure(repository, destinationPath, e);
            return;
        }

        try {
            for (var file : directoryStream) {
                if (!records.contains(file.getFileName())) {
                    // Delete the records.
                    try {
                        Files.delete(file);
                        filesDeleted++;
                        log.debug("{}: Deleted {}", repository.code(), file);
                    } catch (IOException e) {
                        logCleanupFailure(repository, file, e);
                    }
                }
            }
        } finally {
            try {
                directoryStream.close();
            } catch (IOException e) {
                logCleanupFailure(repository, destinationPath, e);
            }
        }

        // Log if files are deleted at INFO level, always log at debug
        if (log.isDebugEnabled()) {
            log.debug(RECORDS_DELETED_LOG_TEMPLATE, repository.code(), filesDeleted);
        } else if (filesDeleted > 0) {
            log.info(RECORDS_DELETED_LOG_TEMPLATE, repository.code(), filesDeleted);
        }
    }

    /**
     * Copy the validated record to the configured destination directory.
     * The folder structure of the source directory is kept.
     *
     * @param validationPath the validated record to copy.
     * @return the destination path, or {@code null} if the copying failed.
     */
    private Path copyToDestination(Path validationPath) {
        Path destinationPath = getDestinationPath(validationPath);

        try {
            // Create all required directories and copy the file
            Files.createDirectories(destinationPath.getParent());
            return Files.copy(validationPath, destinationPath, REPLACE_EXISTING);
        } catch (IOException e) {
            log.error("Error when copying {} to destination directory: {}", validationPath, e.toString());
            return null;
        }
    }

    /**
     * Get a {@link Path} that is mapped to the destination directory.
     * The original path must be relative to the root directory.
     *
     * @param repositoryPath the path to map, normalised using {@link Path#normalize()}.
     * @return the destination path.
     * @throws IllegalArgumentException if the path cannot be relativised against the root directory.
     */
    private Path getDestinationPath(Path repositoryPath) {
        // Convert the absolute path into a relative path from the root XML directory.
        var relativePath = configuration.rootDirectory().relativize(repositoryPath);

        // Use the relative path to construct the destination path
        return configuration.destinationDirectory().resolve(relativePath).normalize();
    }

    private static void logCleanupFailure(Repository repository, Path file, IOException e) {
        log.warn("{}: Couldn't clean up \"{}\": {}", repository.code(), file, e.toString());
    }
}
