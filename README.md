# JEVis

JEVis is an open source system for storing, monitoring and analysing energy and operational data.
It collects measurements from meters, sensors and other systems and processes them into clean data
for charts, dashboards, reports and alarms.

This repository is maintained by [Sun and Charge Germany GmbH](https://github.com/Sun-and-Charge).
It is a fork of the OpenJEVis project, originally developed by Envidatec GmbH. See [NOTICE](NOTICE).

## Features

- Reliable data acquisition from many sources, such as FTP/sFTP, HTTP, SOAP, Modbus, OPC UA,
  e-mail, SQL and DWD weather data, with optional on-demand OpenVPN tunnels
- Data processing: cleaning, limits, gap filling, aggregation and calculations
- Visualisation in the JEVis Control Center: charts, dashboards, maps and meter management
- Back-end services for alarms, reports, notifications and status monitoring
- REST web service and Java API for integration with other systems
- Multilingual user interface (English, German, Russian, Ukrainian, Thai and Arabic)

## Modules

| Module | Description |
|---|---|
| `JEAPI` | Java API of the JEVis system |
| `JEAPI-WS` | Client implementation of the API for the JEVis web service |
| `JECommons` | Common functions shared by all modules, including i18n resources |
| `JEWebService` | REST web service (server) |
| `JEVisControlCenter` | JavaFX desktop application for configuration and analysis |
| `JEWebApp` | Web app (Vue/TypeScript) for analyses and dashboards in the browser, served by the web service at `/app/`, see [JEWebApp/README.md](JEWebApp/README.md) |
| `DataCollector` | Data collection service (`JEDataCollector`) and its data source drivers and parsers |
| `JEDataProcessor` | Data cleaning and processing service |
| `JECalc` | Calculation service |
| `JEReport` | Report service |
| `JEAlarm` | Alarm service |
| `JEStatus` | Status and monitoring service |
| `Notifier` | Notification service |
| `mysqldb` | Database schema and Flyway migrations (profile `jevisserver`) |

## Requirements

- Java 25 for building and running everything (web service, services and Control Center), for example Azul
  Zulu 25; setup guide: [docs/BUILD-JAVA-25.md](docs/BUILD-JAVA-25.md)
- Maven 3.9+
- MySQL (5.7 or newer recommended)
- LibreOffice 5+ (only for reports)
- A Java keystore for the TLS connection of the web service

## Build

Maven runs on Java 25 (`JAVA_HOME`) and builds all modules for Java 25:

```bash
mvn clean install
```

A server does not need the Control Center:

```bash
mvn clean install -pl '!JEVisControlCenter'
```

The Control Center is built as an executable jar with all dependencies:

```bash
java -jar JEVisControlCenter/target/JEVisControlCenter-<version>-jar-with-dependencies.jar
```

To build the server including the database migrations, use the `jevisserver` profile:

```bash
mvn clean install -P jevisserver
```

## Installation (server)

`install.sh` sets up a JEVis server on Linux. It builds the project, creates the configuration files
from `var/templates` in `etc/` and optionally installs the web service as a systemd service.
The service start scripts are in `bin/`.

### Updating the database of an existing server

After every `git pull`, run the migrations with `process-resources` in front: Flyway reads them from
`mysqldb/target/classes/db/migration`, and only `process-resources` copies new ones there from
`src/main/resources`. Without it a new migration is not even listed as "Pending".

```bash
cd mysqldb
mvn process-resources flyway:info      # new migrations "Pending"
mvn process-resources flyway:migrate
mvn flyway:info                        # all migrations "Success"
```

Two migrations were changed after they had been released:
- `V3__Create_Base_Classes.sql`: the classes of the removed ISO 50001 module and the standard text in them were
  taken out;
- `V15__Drop_Duplicate_Sample_Index.sql`: it used MariaDB-only syntax and now also runs on MySQL.

Flyway therefore reports a checksum mismatch ("Validate failed. Migration Checksum mismatch for migration 3")
on databases that were created before. Back up the database first, then run `flyway:repair` once and migrate
as usual. `repair` only corrects the checksums in the table `schema_version`, it does not change any data:

```bash
mysqldump --single-transaction jevis > jevis-backup.sql
cd mysqldb
mvn process-resources flyway:info      # shows applied and pending migrations
mvn process-resources flyway:repair
mvn process-resources flyway:migrate
mvn flyway:info                        # all migrations "Success"
```

The database connection is set in `mysqldb/pom.xml` (`database.url`, `database.username`,
`database.password`) or on the command line, e.g. `-Ddatabase.password=...`. The migrations run on MySQL 8
and MariaDB 10.11. Never run `mvn flyway:clean`: it drops all tables of the database.

## License

JEVis is free software licensed under the
[GNU General Public License version 3](https://www.gnu.org/licenses/gpl-3.0.html) (GPL-3.0-only).
See [LICENSE](LICENSE) and [NOTICE](NOTICE).

The copyright notices of the original authors in the source files are retained, as the GPL requires.
Third-party libraries and bundled resources have their own licenses. The Control Center lists all of
them under **Help > Licenses**. The library list is generated from the Maven dependencies during every
build. Open licensing questions are tracked in [docs/LICENSE-AUDIT.md](docs/LICENSE-AUDIT.md).

## Contributing and support

Please report bugs and feature requests via
[GitHub Issues](https://github.com/Sun-and-Charge/JEVis/issues). Pull requests are welcome.
New source files should carry the GPLv3 header from `JECommons/licenseheader.txt`.
