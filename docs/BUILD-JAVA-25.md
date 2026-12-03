# Building with Java 25

All JEVis modules are built with and for **Java 25**: the shared libraries (JEAPI, JEAPI-WS, JECommons), the web
service, the services (JEDataCollector, JEDataProcessor, JECalc, JEReport, ...) and the Control Center. The Control
Center uses OpenJFX from Maven; no JDK with bundled JavaFX and no Maven toolchain is needed any more.

Older JEVis versions needed a second JDK (Java 8 with JavaFX) for the Control Center. That JDK and
`~/.m2/toolchains.xml` can be removed.

## 1. Install Java 25 (Linux)

Azul Zulu 25 from the Azul package repository (Debian/Ubuntu):

```bash
sudo apt install gnupg ca-certificates curl
curl -s https://repos.azul.com/azul-repo.key | sudo gpg --dearmor -o /usr/share/keyrings/azul.gpg
echo "deb [signed-by=/usr/share/keyrings/azul.gpg] https://repos.azul.com/zulu/deb stable main" \
  | sudo tee /etc/apt/sources.list.d/zulu.list
sudo apt update
sudo apt install zulu25-jdk
```

The JDK is installed to `/usr/lib/jvm/zulu25`. Any other Java 25 JDK works as well; then adjust the paths below.
On a Raspberry Pi or another ARM device that only runs a service (e.g. a JEDataCollector), a 64-bit Java 25
runtime is needed (Zulu and Temurin offer `aarch64` builds).

## 2. Make Java 25 the default

`JAVA_HOME` (used by Maven) and `java` in the `PATH` must be Java 25. For the user that builds and runs JEVis,
`etc/jevis.env` (from `var/templates/jevis.env`) does this already:

```bash
JAVA_HOME=/usr/lib/jvm/zulu25
[ -x "${JAVA_HOME}/bin/java" ] && PATH=${JAVA_HOME}/bin:$PATH
```

For other users, or without `jevis.env`, put the same two lines into `~/.profile`. Check:

```bash
java -version     # openjdk version "25..."
mvn -v            # "Java version: 25..."
```

Maven 3.9 or newer is required.

## 3. Build

```bash
cd ${JEVIS_HOME}
mvn clean install
```

Results:

- web service: `JEWebService/target/JEWebservice-<version>-jar-with-dependencies.jar`
- Control Center: `JEVisControlCenter/target/JEVisControlCenter-<version>-jar-with-dependencies.jar`; start it with
  `java -jar ...` on Java 25. The jar contains the OpenJFX libraries of the operating system it was built on.

A server that only runs the web service and the services can leave out the Control Center:

```bash
mvn clean install -pl '!JEVisControlCenter'
```

The database migrations (`mysqldb`) are not part of the normal build. Apply them separately, see the README.

### Check the class file version

```bash
# class file major version 69 = Java 25
od -An -j7 -N1 -tu1 JECommons/target/classes/org/jevis/commons/cli/AbstractCliApp.class
od -An -j7 -N1 -tu1 JEVisControlCenter/target/classes/org/jevis/jeconfig/JEConfig.class
```

## Windows (developer machine)

- Zulu 25 JDK, e.g. `C:\Program Files\Zulu\zulu-25`, set as `JAVA_HOME` and first in `PATH`.
- In IntelliJ IDEA, set the project SDK and all module SDKs to Java 25.

## Troubleshooting

| Message | Cause | Fix |
|---------|-------|-----|
| `invalid target release: 25` / `release version 25 not supported` | Maven runs on an older JDK | Set `JAVA_HOME` to Java 25 (step 2) |
| `UnsupportedClassVersionError ... class file version 69.0` when starting a service | Started with an old `java` | Start it with Java 25 (`jevis.env`, `bin/...` scripts) |
| `Cannot find matching toolchain definitions ... version='1.8'` | An old JEVis version is built | Check out the current version; it needs no toolchain |
