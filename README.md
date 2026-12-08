# HMPPS Prison Users API

[![Ministry of Justice Repository Compliance Badge](https://github-community.service.justice.gov.uk/repository-standards/api/hmpps-prison-users-api/badge?style=flat)](https://github-community.service.justice.gov.uk/repository-standards/hmpps-prison-users-api)
[![Docker Repository on ghcr](https://img.shields.io/badge/ghcr.io-repository-2496ED.svg?logo=docker)](https://ghcr.io/ministryofjustice/hmpps-prison-users-api)
[![API docs](https://img.shields.io/badge/API_docs_-view-85EA2D.svg?logo=swagger)](https://prison-users-api-dev.prison.service.justice.gov.uk/swagger-ui/index.html)
[![Event docs](https://img.shields.io/badge/Event_docs-view-85EA2D.svg)](https://studio.asyncapi.com/?url=https://raw.githubusercontent.com/ministryofjustice/hmpps-prison-users-api/main/async-api.yml&readOnly)

# Features
API supporting the management of Prison system users, including their caseloads and roles.

# Instructions

## Tests
The integration tests run against PostgreSQL, not H2. The `test` profile activates the `local-postgres` profile, which
connects to `jdbc:postgresql://localhost:5434/prison-users-api-db` with user `admin` and password `admin_password`
(see `src/main/resources/application-local-postgres.yml`).

Start the local test database before running the tests:

```bash
docker compose -f docker-compose-test.yml up -d
```

Then run the tests:

```bash
./gradlew test
```

LocalStack, used by the domain event tests, is started automatically with Testcontainers, so Docker must be running.

Stop the database when you have finished:

```bash
docker compose -f docker-compose-test.yml down
```

The CI pipeline starts a PostgreSQL service with the same database and credentials before running the Gradle checks.

## Running locally
TODO

## HMPPS domain events
This service publishes a number of domain events to the HMPPS domain event bus, as follows:

- `prison-users.user.account.unlocked` domain event raised when a prison system user is unlocked.
- `prison-users.user.name.updated` domain event raised when a prison system user's name is updated.

### Publish -> prison-users.user.account.unlocked
The message is published via amazon sns. The payload is defined below.
```json
{
   "eventType": "prison-users.user.account.unlocked",
   "occurredAt": "2021-02-08T14:41:11.526762Z", // ISO offset date time when the event occurred
   "version": 1, 
   "description": "Prison user account has been unlocked",   
   "additionalInformation": { "userId": "11111111-2222-3333-4444-555555555555", "legacyStaffId": "12345", "username": "ATURNER_GEN" }
}
```
### Publish -> prison-users.user.name.updated
The message is published via amazon sns. The payload is defined below.
```json
{
   "eventType": "prison-users.user.name.updated",
   "occurredAt": "2021-02-08T14:41:11.526762Z", // ISO offset date time when the event occurred
   "version": 1, 
   "description": "Prison user name has been updated",   
   "additionalInformation": { "userId": "11111111-2222-3333-4444-555555555555", "legacyStaffId": "12345", "username": "ATURNER_GEN" }
}
```

### Publish -> prison-users.user.email.updated
The message is published via amazon sns. The payload is defined below.
```json
{
   "eventType": "prison-users.user.email.updated",
   "occurredAt": "2021-02-08T14:41:11.526762Z", // ISO offset date time when the event occurred
   "version": 1, 
   "description": "Prison user email has been updated",   
   "additionalInformation": { "userId": "11111111-2222-3333-4444-555555555555", "legacyStaffId": "12345", "username": "ATURNER_GEN" }
}
```

### Publish -> prison-users.user.logon.date.recorded
The message is published via amazon sns. The payload is defined below.
```json
{
   "eventType": "prison-users.user.logon.date.recorded",
   "occurredAt": "2021-02-08T14:41:11.526762Z", // ISO offset date time when the event occurred
   "version": 1, 
   "description": "Prison user logon date has been recorded",   
   "additionalInformation": { "userId": "11111111-2222-3333-4444-555555555555", "legacyStaffId": "12345", "username": "ATURNER_GEN" }
}
```

### Publish -> prison-users.user.active.caseload.updated
The message is published via amazon sns. The payload is defined below.
```json
{
   "eventType": "prison-users.user.active.caseload.updated",
   "occurredAt": "2021-02-08T14:41:11.526762Z", // ISO offset date time when the event occurred
   "version": 1, 
   "description": "Prison user active caseload has been updated",
   "additionalInformation": { "userId": "11111111-2222-3333-4444-555555555555", "legacyStaffId": "12345", "username": "ATURNER_GEN" }
}
```

### Publish -> prison-users.user.accessible.caseloads.updated
The message is published via amazon sns. The payload is defined below.
```json
{
   "eventType": "prison-users.user.accessible.caseloads.updated",
   "occurredAt": "2021-02-08T14:41:11.526762Z", // ISO offset date time when the event occurred
   "version": 1, 
   "description": "Prison user accessible caseloads has been updated",
   "additionalInformation": { "userId": "11111111-2222-3333-4444-555555555555", "legacyStaffId": "12345", "username": "ATURNER_GEN" }
}
```

## Running the application locally

The application comes with a `dev` spring profile that includes default settings for running locally. This is not
necessary when deploying to kubernetes as these values are included in the helm configuration templates -
e.g. `values-dev.yaml`.

There is also a `docker-compose.yml` that can be used to run the application, HMPPS Auth and LocalStack
(SNS/SQS for domain events) in Docker.

```bash
docker compose pull && docker compose up
```

will run the application, HMPPS Auth and LocalStack within a local docker instance.

The `dev` profile uses LocalStack at `http://localhost:4566` in region `eu-west-2`. The HMPPS SQS starter
automatically creates the `hmpps-domain-events` SNS topic, configured as `domainevents`, on startup.
Compose overrides `HMPPS_SQS_LOCALSTACK_URL` to `http://localstack:4566` for the application container.
This allows `PUT /users/{username}/unlock-user` to publish its domain event locally. The endpoint still
requires an existing user and a token with `ROLE_MANAGE_NOMIS_USER_ACCOUNT`.

### Running the application in Intellij

```bash
docker compose pull && docker compose up --scale hmpps-prison-users-api=0
```

will start HMPPS Auth and LocalStack without the application container. The application should then be started
with a `dev` active profile in Intellij, with `HMPPS_AUTH_URL=http://localhost:8090/auth`. The `dev` profile uses an
in-memory H2 database.
For a local PostgreSQL database, also start `docker-compose-test.yml` and use both `dev` and `local-postgres`
profiles; the `dev` profile supplies the local SNS configuration.

### Building and running the docker image locally

The `Dockerfile` relies on the application being built first. Steps to build the docker image:
1. Build the jar files
```
./gradlew clean assemble
```
2. Copy the jar files to the base directory so that the docker build can find them
```
cp build/libs/*.jar .
```
3. Build the docker image with required arguments
```
docker build --build-arg GIT_REF=21345 --build-arg GIT_BRANCH=bob --build-arg BUILD_NUMBER=$(date '+%Y-%m-%d') .
```
4. Run the docker image, setting the auth url so that it starts up
```
docker run -e HMPPS_AUTH_URL="https://sign-in-dev.hmpps.service.justice.gov.uk/auth" <sha from step 3>
```
