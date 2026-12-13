# TSUN Solar (Android)

An on-grid solar dashboard for TSUN microinverters (built and tested against the TSOL-MX1000 field list), reading the same cloud as the TSUN Smart app.
The dashboard is `app/src/main/assets/index.html`; the Android wrapper adds native HTTP, notifications, background running, sharing and a home-screen widget.

## First run
1. Sign in with the TSUN Smart e-mail and password.
2. Settings: panel watts and count, tilt and facing, "Use my location" (for the weather forecast), unit price, export price, system cost, subsidy, KSEB bill day.
3. Turn on "Keep running in the background" so the app records the whole day's curve.

## Building the APK (GitHub, no Android Studio)
1. Create a **private** repository and push this folder to its `main` branch. Do not push the `signing/` folder (it is in `.gitignore`).
2. In the repository: Settings > Secrets and variables > Actions > New repository secret. Add two secrets:
   - `KEYSTORE_B64`: the whole text of `signing/KEYSTORE_B64.txt`
   - `KEYSTORE_PASS`: the text of `signing/KEYSTORE_PASS.txt`
3. Open the Actions tab, open the latest "Build APK" run, download `TsunSolar-apk`, unzip and install `app-debug.apk`.

Every build is signed with the same key, so new versions install over the old one without uninstalling.
Keep `signing/` safe and off GitHub: without it, future versions cannot update the installed app.

## Where the data comes from
The TSUN Smart cloud API at `pro.talent-monitoring.com` is not documented by TSUN. Calls follow what was observed from the TSUN Smart app
(see github.com/MarcusStockhaus/ha-tsun-smart-unofficial, docs/API.md):
- `POST /oauth2-s/oauth/token` (password as SHA-256 hex, client `sdl_client`)
- `POST /station-s/station/query/list` (plants)
- `GET /station-s/station/statistic/current/flow/{station}` (power and today's kWh)
- `GET /station-s/{station}/device/common` (devices; type 15 = microinverter, 18 = logger)
- `POST /device-s/device-monitor/current-data` (every value on the TSUN Smart device screen)
- `GET /device-s/device-monitor/get-communication/{device}` (Wi-Fi signal)
- Turbo live: WebSocket `wss://push.talent-monitoring.com/`

The cloud updates about every 5 minutes. The day curve is built from the app's own readings.
"Test history endpoints" (Settings > Connection log) tries a few likely history URLs and remembers one that works.
Weather and sunlight come from Open-Meteo (free, no key).
