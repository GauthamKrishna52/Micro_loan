# Deploying the API to Render

The API runs as a Docker web service and connects to a separate Render Postgres database. The Docker image contains the Java runtime and packaged Spring Boot application; database credentials and the JWT signing secret are provided at runtime.

## Configure the web service

1. Create a Render Postgres database and choose a region.
2. Create a Render **Web Service** from this repository, select **Docker**, and use the same region as the database.
3. In the web service's environment settings, add:

   | Variable | Value |
   | --- | --- |
   | `SPRING_DATASOURCE_URL` | `jdbc:postgresql://<internal-host>:5432/<database-name>` from the database's internal connection details |
   | `SPRING_DATASOURCE_USERNAME` | The database's generated application username |
   | `SPRING_DATASOURCE_PASSWORD` | The database's generated password; mark it secret |
   | `JWT_SECRET` | A newly generated random value of at least 32 characters; mark it secret |
   | `GOOGLE_OAUTH_WEB_CLIENT_ID` | The OAuth 2.0 **Web application** client ID; used as the allowed audience when verifying Google ID tokens |
   | `APP_COOKIE_SECURE` | `true` |
   | `APP_COOKIE_PATH` | `/api/auth` |
   | `SPRING_JPA_SHOW_SQL` | `false` |
   | `SPRING_JPA_FORMAT_SQL` | `false` |
   | `SPRING_JPA_HIBERNATE_DDL_AUTO` | `update` for the first deployment |

   Generate a JWT key locally with `openssl rand -base64 48`, then paste it directly into Render's secret environment variable field. Do not put the value in this repository or in a Docker build argument. Render supplies `PORT`; Spring Boot listens on it automatically.

4. Deploy. Render terminates HTTPS in front of the container. Set the mobile app's `EXPO_PUBLIC_API_URL` to the deployed `https://<service>.onrender.com` URL.

Use Render's internal Postgres host because the API and database are in the same region. Build the JDBC URL from that host, port, and database name; do not paste Render's `postgres://` connection string directly into `SPRING_DATASOURCE_URL`.

## Neon compute usage and uptime monitoring

When using Neon instead of Render Postgres, configure the JDBC URL with the
Neon host, database name and required SSL settings. The application uses an
on-demand HikariCP pool: no minimum idle connections, no periodic keepalive
queries, and idle connections are eligible for removal after 60 seconds.
This allows the database to suspend when there is no activity.

Point UptimeRobot at `GET https://<service>.onrender.com/health`.
It returns HTTP 200 without querying PostgreSQL or authenticating a user.
This is a liveness check only; it does not indicate database availability.
Avoid monitoring a database-backed endpoint if the aim is to allow Neon to
sleep. If a database quota is exhausted, wait for access to be restored
before redeploying: Spring Boot still requires database access at startup.

## Local development

Copy `.env.example` to `.env`, enter your local database password, and generate a local `JWT_SECRET`. Spring Boot does not automatically load `.env`; export the values before launching the app or add them to your IDE run configuration. `.env` is ignored by Git.

To build and run the container locally, use a database reachable from inside Docker and pass the same environment variables at runtime:

```bash
docker build -t microloan-api .
docker run --rm -p 8080:8080 --env-file .env microloan-api
```

## Database schema note

The project currently has no versioned database migrations. `update` lets Hibernate create or update the schema on initial deployment. Keep a backup of important production data, and add migrations before making future schema changes. Once an initial schema is established and migrations are in place, switch `SPRING_JPA_HIBERNATE_DDL_AUTO` to `validate`.

### Shared settlements

Deploy the API before releasing the mobile client that calls `POST /api/transactions/settlements`. The new nullable column marks offline payments that settle a shared suggestion. Historical rows can remain null. With Hibernate schema updates enabled, the column is added automatically. For a manually managed PostgreSQL schema, apply this before starting the updated API.

```sql
ALTER TABLE money_transaction ADD COLUMN IF NOT EXISTS shared_settlement boolean;
```

The API rebuilds older balance snapshots on demand. Pending shared repayments and settlements reduce the suggested amount for both participants. Confirmed balances only change after the recipient confirms.

## Secret rotation

The old local database password and sample JWT signing key have been removed from `application.properties`. If either value was ever committed or shared, changing the current file is not enough: rotate the database password and deploy a new JWT key. Replacing the JWT key invalidates all current access tokens.

## Optional phone discovery

Set PHONE_LOOKUP_SECRET on Render to a dedicated random value (generate with
`openssl rand -hex 32`). Use the same value on every instance and retain it
across deployments. Missing, blank or short values (under 32 characters)
disable new phone claims and valid number lookups with HTTP 503. Other features
continue to work. Hibernate schema update creates the user_phone table.
Only a keyed lookup digest and last four digits are retained for each linked
number. Changing the key requires a planned reset and re-entry of numbers,
since the original digits cannot be recovered. Keep request body logging off.

All routes below require the existing Owe access token.

- PUT /api/users/phone accepts `{"phoneNumber":"9876543210","discoverable":true}`.
  Omitting discoverable defaults to false on a new or changed number and
  preserves the choice on an unchanged number. A conflicting claim returns 409.
- GET /api/users/phone returns lastFour (null if absent), discoverable and verified.
- PATCH /api/users/discoverability accepts `{"discoverable":false}`.
- DELETE /api/users/phone removes the number and releases the claim.
- POST /api/users/contacts/match accepts `{"phoneNumbers":["9876543210"]}`.
  Send up to 500 numbers per batch, without names. Local mobile numbers assume
  India. Use international +country-code format elsewhere. Invalid entries
  are ignored. Results include index (first zero-based input position), id,
  name, username and verified. Join locally by index. Filter existing connections
  and pending requests by id when rendering suggestions. Clear local matches
  when access is revoked or the account changes.

Numbers are self-reported. Anyone can claim an unused number. Show the Owe
username alongside the saved contact name. Never treat a match as proof of
identity, authorization, or account recovery. Discovery does not create a
connection. Each account has 5,000 units per UTC hour per running instance.
Each lookup costs one unit per input with a minimum of 50. A phone claim
costs 250. The limit resets on restart and is not shared across replicas.

Run the phone API tests from the backend directory with
`./mvnw -Dspring.profiles.active=h2 -Dtest=PhoneApiTests test` in a shell
without datasource environment overrides. H2 is a test-only dependency.
