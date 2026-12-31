# Weatherboard

Weatherboard is a stylish Android weather app with saved places, color-coded forecast cards, provider choice, severe-weather alerts, and configurable home-screen widgets.

## Screenshots

**Condition-card examples — clear, overcast, and drizzle**

<img src="docs/screenshots/places.png" alt="Three Weatherboard condition cards: clear California in amber, overcast London in slate, and drizzling Sydney in blue" width="100%" />

**Rainy forecast detail**

<img src="docs/screenshots/forecast.png" alt="Paris light-rain forecast shown with Weatherboard's blue rain palette and hourly outlook" width="58%" />

## Features

- Save and search for multiple cities and postal codes; reorder place cards with drag and drop.
- View current conditions, hourly forecasts, a seven-day outlook, and a vertical forecast summary.
- Choose a forecast provider: Open-Meteo, Bright Sky / DWD, Yr / MET Norway, or Weather.gov / U.S. National Weather Service.
- Configure severe-alert checks to use Automatic, MeteoAlarm, or the U.S. National Weather Service. MeteoAlarm covers supported European countries and NWS is U.S.-only. Checks run when forecasts refresh; there is no background polling service.
- Add Compact, Standard, or Forecast home-screen widgets. Choose a place for each widget, adjust its background transparency, and optionally show the date.
- Enable an ongoing weather notification and choose its place independently of the selected forecast screen.
- Use Celsius or Fahrenheit; the initial choice follows the device's measurement locale.
- Cache forecasts locally for a responsive, network-aware experience.

## Requirements and build

- Android 9 (API 28) or newer.
- Android SDK Platform 37 and a Java 17 JDK (Android Studio's bundled JDK works).

Run the local unit tests and build a debug APK:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug --no-daemon --console=plain
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The current release is **1.0.0** (`versionCode` 30), recorded in `version.properties`. For the next patch release, run `./gradlew :app:bumpPatchVersion` as a separate command; it advances the version to **1.0.1** and increments `versionCode`. Repeat once for each later patch release. Ordinary debug/release builds do not change version numbers automatically.

## Weather data and attribution

Forecast and alert providers are independent services with their own terms, coverage, quotas, and attribution requirements. The app does not bundle weather data.

- **Open-Meteo:** attribution is displayed in-app; the free API is for non-commercial use and requires CC BY 4.0 attribution and compliance with its request limits. See [Open-Meteo terms](https://open-meteo.com/en/terms).
- **Bright Sky / DWD:** Bright Sky relays German Weather Service data. See [Bright Sky documentation](https://brightsky.dev/docs/) and follow the source data terms.
- **Yr / MET Norway:** global forecast data with a conservative request interval. See [MET Norway API terms](https://api.met.no/doc/TermsOfService).
- **Weather.gov / NWS:** U.S.-only forecast and alert coverage. See the [NWS API documentation](https://www.weather.gov/documentation/services-web-api).
- **MeteoAlarm:** official warnings for supported European countries, read from public country feeds. Coverage varies by country.

The app's source license does not grant rights to third-party weather data or services; check each provider's current terms before use or redistribution.

## Project status

Weatherboard is a personal project. Forecast quality and provider availability vary by region. Severe-alert delivery is refresh-triggered and has not been verified against a live warning in every supported region.

## License

The project-authored software is licensed under the **PolyForm Noncommercial License 1.0.0**; see [`LICENSE`](LICENSE). This is source-available software, **not OSI-approved open-source software**. Commercial use is not permitted by this license; request separate permission from the copyright holder if you need commercial rights.

Provider data and services are not covered by the project license and retain their own terms and attribution requirements.
