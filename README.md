# CESSDA Metadata Validator: Command Line Runner

[![Build Status](https://jenkins.cessda.eu/buildStatus/icon?job=cessda.cmv.console%2Fmain)](https://jenkins.cessda.eu/job/cessda.cmv.console/job/main/)
[![Quality Gate Status](https://sonarqube.cessda.eu/api/project_badges/measure?project=eu.cessda.cmv%3Acmv-console&metric=alert_status)](https://sonarqube.cessda.eu/dashboard?id=eu.cessda.cmv%3Acmv-console)
[![Coverage](https://sonarqube.cessda.eu/api/project_badges/measure?project=eu.cessda.cmv%3Acmv-console&metric=coverage)](https://sonarqube.cessda.eu/dashboard?id=eu.cessda.cmv%3Acmv-console)
[![SQAaaS badge shields.io](https://img.shields.io/badge/sqaaas%20software-silver-lightgrey)](https://api.eu.badgr.io/public/assertions/8SNeVp5IRnuOh-3slKwOMg "SQAaaS silver badge achieved")

This repository contains the source code for a command line application of the CESSDA Metadata Validator.

## Prerequisites

Java 11 or greater is required to build and run this application.

## Quick Start

1. Check prerequisites and install any required software.
2. Clone the repository to your local workspace.
3. Build the application using `.\mvnw clean verify`.
4. Run the application using the following command: `.\mvnw exec:java`.

## Project Structure

This project uses the standard Maven project structure.

```
<ROOT>
├── .mvn                # Maven wrapper.
├── src                 # Contains all source code and assets for the application.
|   ├── main
|   |   ├── java        # Contains release source code of the application.
|   |   └── resources   # Contains release resources assets.
|   └── test
|       ├── java        # Contains test source code.
|       └── resources   # Contains test resource assets.
└── target              # The output directory for the build.
```

## Technology Stack

Several frameworks are used in this application.

| Framework/Technology                                                              | Description                               |
|-----------------------------------------------------------------------------------|-------------------------------------------|
| [CESSDA Metadata Validator](https://cmv.cessda.eu)                                | Validates XMLs according to the CMM       | 
| [Jib](https://github.com/GoogleContainerTools/jib)                                | Java Docker/OCI image builder             |
| [Jackson](https://github.com/FasterXML/jackson)                                   | JSON/YAML Serializer/Deserializer         |
| [logstash-logback-encoder](https://github.com/logstash/logstash-logback-encoder/) | JSON Encoder for Logback                  |
| [Apache Commons IO](https://commons.apache.org/proper/commons-io/)                | Library of utilities for IO functionality |

## Running

The validator takes 1 argument, the directory to validate, and 2 optional parameters.

1. `--destination` - the destination to copy valid records
2. `--report-directory` - the directory to create CSV reports

The validator searches the validation directory for repository definitions stored in `pipeline.json` files. When found, the validator parses these files and loads the repository configuration stored in them. The validator validates all XMLs in the same directory as the `pipeline.json` using the configured profile.

If `--destination` is set, any valid files are copied to the set directory keeping the folder structure intact. The `pipeline.json` file is copied as well.

If `--report-directory` is set, CSV reports are saved to the set directory. For each repository an overall CSV is created and an individual report is created for each record that issues were found in.

The validator supports the CESSDA pipeline metadata model, specified at <https://github.com/cessda/cessda.cdc.versions/blob/main/DEVELOPER_DOCUMENTATION.md#pipeline-metadata-model>
