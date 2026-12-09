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

import org.apache.commons.cli.*;
import org.apache.commons.io.FilenameUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.xml.sax.SAXException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.concurrent.CompletableFuture;

public class Validator {

    private static final Logger log = LoggerFactory.getLogger(Validator.class);



    // Logging constants
    private static final String MDC_KEY = "validator_job";
    static final String REPO_NAME = "repo_name";





    private final Configuration configuration;
    private final ObjectMapper objectMapper;

    private final PIDValidator pidValidator = new PIDValidator();
    private final ProfileValidator profileValidator = new ProfileValidator();
    private final SchemaValidator schemaValidator = new SchemaValidator();


    public Validator(Configuration configuration, ObjectMapper objectMapper) throws SAXException {
        this.configuration = configuration;
        this.objectMapper = objectMapper;
    }

    public static void main(String[] args) throws IOException, ParseException, SAXException {

        // Command line options
        var destinationOption = new Option("d", "destination", true, "The destination directory to copy validated records");
        var reportOption = new Option("r", "report-directory", true, "The directory to write CSV reports to");

        // Option types
        destinationOption.setType(Path.class);
        reportOption.setType(Path.class);

        // Add options to the commandline
        var options = new Options();
        options.addOption(destinationOption);
        options.addOption(reportOption);

        // Command line parser
        CommandLine commandLine;
        try {
            commandLine = new DefaultParser().parse(options, args);
        } catch (ParseException e) {
            System.err.println(e.getMessage());
            var helpFormatter = HelpFormatter.builder().setPrintWriter(new PrintWriter(System.err)).get();
            helpFormatter.printHelp("validator <baseDirectory>", options, true);
            System.exit(1);
            return;
        }

        // Extract the arguments list
        var argList = commandLine.getArgList();

        // Exit if the command line argument list is empty
        if (argList.isEmpty()) {
            var helpFormatter = HelpFormatter.builder().setPrintWriter(new PrintWriter(System.err)).get();
            helpFormatter.printHelp("validator <baseDirectory>", options, true);
            System.exit(1);
            return;
        }

        // Parse the first argument as the base path
        var baseDirectory = Path.of(argList.getFirst());

        // Optional configuration
        Path destinationDirectory = null;
        Path reportDirectory = null;

        // Extract paths
        if (commandLine.hasOption(destinationOption)) {
            destinationDirectory = commandLine.getParsedOptionValue(destinationOption);
        }
        if (commandLine.hasOption(reportOption)) {
            reportDirectory = commandLine.getParsedOptionValue(reportOption);
        }

        // Instance the validator
        var objectMapper = new ObjectMapper();
        var configuration = new Configuration(baseDirectory, destinationDirectory, reportDirectory);
        var validator = new Validator(configuration, objectMapper);

        // Set the job ID from the current time
        var timestamp = OffsetDateTime.now().toString();

        // Discover repositories from instances of pipeline.json
        MDC.put(MDC_KEY, timestamp);

        // Walk the directories
        var completableFutures = DirectoryWalker.walkDirectory(baseDirectory, objectMapper, validator::validateRepository);
        CompletableFuture.allOf(completableFutures.toArray(CompletableFuture[]::new)).join();
    }

    void validateRepository(Path repositoryPath, Repository repositoryConfiguration) {
        try {
            var repositoryValidator = new RepositoryValidator(
                    configuration,
                    repositoryConfiguration,
                    repositoryPath,
                    objectMapper,
                    pidValidator,
                    profileValidator,
                    schemaValidator
            );

            repositoryValidator.validate();
        } catch (IOException e) {
            log.error("{}: Could not create reports: {}", repositoryConfiguration.code(), e.getMessage());
        }
    }

    static boolean xmlPathFilter(Path entry) {
        return FilenameUtils.isExtension(entry.toString(), "xml");
    }

    /**
     * Convert a string into a path, replacing invalid characters with "-".
     *
     * @param input the string to convert.
     * @throws InvalidPathException if the position of the character which cannot be converted is unknown.
     */
    static Path convertStringToPath( String input )
    {
        while ( true )
        {
            try
            {
                return Path.of( input );
            }
            catch ( InvalidPathException e )
            {
                // Rethrow if the position of the character which caused the error is unknown
                if ( e.getIndex() == -1 )
                {
                    throw e;
                }

                var errorChar = input.charAt( e.getIndex() );
                input = input.replace( errorChar, '-' );
            }
        }
    }
}
