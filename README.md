# iRail

[![License AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-brightgreen.svg)](http://www.gnu.org/licenses/agpl-3.0.html) [![Join the chat at https://gitter.im/iRail/iRail](https://badges.gitter.im/Join%20Chat.svg)](https://gitter.im/iRail/iRail?utm_source=badge&utm_medium=badge&utm_campaign=pr-badge&utm_content=badge)

iRail supports digital creativity concerning mobility in Belgium. This is an attempt to make the railway time schedules
in Belgium easily available for anyone.

Our main site consists of a very easy mobile website to look up time schedules using our own API.

Native applications using the iRail API and created or supported by the iRail team are named BeTrains and RailerApp.

## API Documentation ##

API Documentation can be found at [https://docs.irail.be]().

### JSON API v2

Station identifiers are nine-digit strings with leading zeroes. Canonical vehicle identifiers use the form `IC537` or
`BUS537`. The API uses
Brussels local time for dates and times without an explicit offset. Use `lang` to select a response language.

| Endpoint                           | Example                                                                         |
|------------------------------------|---------------------------------------------------------------------------------|
| Find stops by name                 | `/v2/stops?name=Antwerpen&lang=en`                                              |
| Get a stop                         | `/v2/stops/008821006`                                                           |
| Departures from a stop             | `/v2/stops/008821006/departures`                                                |
| Arrivals at a stop                 | `/v2/stops/008821006/arrivals`                                                  |
| Plan a journey                     | `/v2/journeys/008821006/008814001?departAt=2026-11-21T12:30`                    |
| Resolve a vehicle and service date | `/v2/datedvehiclejourneys/lookup?vehicleRef=IC%20537&datetime=2026-11-22T00:15` |
| Get a dated vehicle journey        | `/v2/datedvehiclejourneys/IC537/2026-11-21`                                     |
| Get a dated train’s composition    | `/v2/datedvehiclejourneys/IC537/2026-11-21/composition`                         |

Omit `name` to list all stops. A search with no matches returns an empty `stops` list.
Journey planning accepts either `departAt` or `arriveBy` as an ISO 8601 date-time. Omit both to search for departures
from the current time. Stop boards accept an optional ISO 8601 `datetime` query parameter.

Vehicle lookup requires `vehicleRef` and an ISO 8601 `datetime`. It accepts references such as `IC537`, `537`, `IC 537`,
and `BUS537`, and returns `vehicleId`, `journeyStartDate`, and the URL of the resolved journey. A run still in progress
after midnight keeps its original service start date. Use that date in the journey and composition paths.

A dated vehicle journey returns its identifier, service start date, and available direction information in
`summary`. Station board calls, vehicle journey legs, and the composition endpoint include the same fields in
`datedVehicleJourney`. A vehicle call can include an arrival, a departure, or both.

When composition is available, `composition.segments` lists the formations in journey order. At a formation
change, a station board arrival uses the incoming formation and a departure uses the outgoing formation.
A journey leg can span several segments. For example, a response can include the following composition.

```json
{
  "composition": {
    "segments": [
      {
        "fromStationId": "008821006",
        "toStationId": "008814001",
        "units": [
          {
            "type": "M7",
            "subtype": "M7B",
            "seatsFirstClass": 0,
            "seatsSecondClass": 64
          }
        ],
        "statistics": {
          "sampleCount": 12,
          "p10": 6,
          "median": 8,
          "p90": 10
        }
      }
    ]
  }
}
```

Historical statistics count passenger carriages for the same train and segment. They use the preceding eight weeks,
grouping Monday–Thursday together and Friday, Saturday, and Sunday separately. Belgian public holidays are excluded
from the baseline. A segment can contain statistics alone when its formation is unavailable. The dedicated
composition endpoint also supplies the formation's source and available rolling-stock and facility details.

## Installation for development purposes ##

* Step 1: Clone this repo
* Step 2: Set environment variables
    * `nmbs_riv_key` should contain a valid API key for the internal NMBS RIV API.
    * `spring_datasource_url`, `spring_datasource_username` and `spring_datasource_password` should point to a
      PostgreSQL database.
* Step 4: Run the docker container
* Step 5: Enjoy your own iRail API at http://localhost:8080/.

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
