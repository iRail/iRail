# iRail

[![License AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-brightgreen.svg)](http://www.gnu.org/licenses/agpl-3.0.html) [![Join the chat at https://gitter.im/iRail/iRail](https://badges.gitter.im/Join%20Chat.svg)](https://gitter.im/iRail/iRail?utm_source=badge&utm_medium=badge&utm_campaign=pr-badge&utm_content=badge)

iRail supports digital creativity concerning mobility in Belgium. This is an attempt to make the railway time schedules
in Belgium easily available for anyone.

Our main site consists of a very easy mobile website to look up time schedules using our own API.

Native applications using the iRail API and created or supported by the iRail team are named BeTrains and RailerApp.

## API Documentation ##

API Documentation can be found at [https://docs.irail.be]().

## Installation for development purposes ##

* Step 1: Clone this repo
* Step 2: Set environment variables
    * `nmbs_riv_key` should contain a valid API key for the internal NMBS RIV API.
    * `spring_datasource_url`, `spring_datasource_username` and `spring_datasource_password` should point to a
      PostgreSQL database.
* Step 4: Run the docker container
* Step 5: Enjoy your own iRail API at http://localhost:8080/.

### Incoming request rate limit

Set `IRAIL_HTTP_LIMIT_RPM_PER_IP=60` to allow 60 requests per client IP in a
60-second window across all HTTP routes, including health checks and metrics.
The limit is local to each Java app instance. Leave the variable unset or set it
to `0` to disable the limiter. Requests over the limit receive HTTP 429 with a
`Retry-After` header and generate an ERROR log with the resolved client IP
and User-Agent.

Each minute with accepted traffic produces one INFO log with the counts by IP,
including allowlisted requests.

Set `IRAIL_HTTP_RATE_LIMIT_ALLOWLIST` to a comma-separated list of exact IPv4 or
IPv6 addresses, for example `192.0.2.10,2001:db8::10`. Allowlisted addresses
bypass the limiter on every route.

When Tomcat processes a request from a trusted proxy, the limiter uses the first
address left in `X-Forwarded-For` (or the configured Tomcat remote IP header).
If that entry is absent or invalid, it uses Tomcat's resolved remote address.
The ingress must sanitize caller-supplied forwarding headers.

### BMC timetable and realtime feeds

The static timetable defaults to FlatTurtle's BMC NMBS/SNCB archive. GTFS-RT
defaults to the corresponding FlatTurtle BMC mirror. Configure
`GTFS_RT_APIKEY` with the mirror token; it is sent in the `x-rt-token` header.
The mirror keeps the BMC partner key server-side. No credential is checked in.

To use BMC directly instead, set `GTFS_RT_URL` to
`https://api-management-discovery-production.azure-api.net/api/gtfs/feed/nmbssncb/rt/trip-update?format=protobuf`,
`GTFS_RT_APIKEYHEADER=bmc-partner-key`, and `GTFS_RT_APIKEY` to your BMC partner key.
Use the matching BMC static archive: the legacy HAFAS realtime feed's trip IDs
are not interchangeable with BMC's. BMC namespaced trip, stop and service IDs
are preserved internally; numeric station IDs are extracted for API/RIV lookups.

Polling defaults to 30 seconds (`GTFS_RT_POLLMS=30000`). HTTP 401, 403 and 429
start a backoff using numeric `Retry-After` seconds, or five minutes when that
header is absent or not numeric. A failed fetch leaves the previous realtime
data in memory; these patches do not add a freshness expiry.

### Caching and performance ###

iRail caches large amounts of data in memory. At least 2GB RAM is required.
When using the docker image, use the `JAVA_TOOL_OPTIONS` environment variable to set memory flags, for example
`-Xms1200M -Xmx1700M`.

GTFS calendar dates are filtered during ingestion using `gtfs.static.range.back` and `gtfs.static.range.forward`,
in days, including both boundary dates. These settings default to 2 days in the past and 62 days in the future.
Trips and stop times without service in this window are excluded from the internal model.

## Update stations list ##

Stations are stored in the stations database table. They can be filled with data from
the [provided SQL file](data/irail-stations-20260401.sql). A complete list of stations can be found in
the [irail/stations](https://github.com/irail/stations) repository.

## More links ##

* Our GTFS data dumps: http://gtfs.irail.be/
* Issue tracker: https://github.com/iRail/iRail/issues
* Just use our HTTP API: http://api.irail.be/
* BeTrains for Android app source code: https://github.com/iRail/BeTrains-for-Android
* Other repositories: https://github.com/iRail
