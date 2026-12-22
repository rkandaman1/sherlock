# Architecture notes

## Upstream engine and data

The upstream Python CLI loads `sherlock_project/resources/data.json` and probes each site's `url` (or `urlProbe`) using the manifest's `request_method`, `request_payload`, `headers`, and `regexCheck`. By default it uses HEAD for status-code detection and GET for message/response-url detection. A site is claimed when no configured absence marker is found, or when the response status is successful for a status-code/response-url rule. Network exceptions are unknown results; known WAF challenge pages must not be reported as matches. Upstream currently has 481 sites and a 104 KB manifest; only 3 manifest request methods are customized (GET/POST) and only 3 detection rule types are present. Dependencies of the Python CLI include requests, requests-futures, pandas, openpyxl, colorama, and related CLI/runtime packages. Embedding this complete Python stack would add maintenance and package overhead, so this client implements those manifest-level request and detection rules in Kotlin/OkHttp instead.

## App layers

- Compose UI: `ui/InvestigationScreen.kt` accepts single/bulk usernames, shows progress/history/results, filters statuses, opens profile URLs, adjusts settings, and invokes Android's create-document picker.
- MVVM: `ui/InvestigationViewModel.kt` validates input, persists settings, observes Room flows, and enqueues/cancels unique work.
- Background execution: `worker/SearchWorker.kt` runs only with network connectivity, persists individual results/progress, and honors cancellation.
- Search domain: `data/SherlockSearchEngine.kt` applies manifest regexes, interpolates URL/body templates, enforces a semaphore limit and delays, classifies supported rules, flags network failures as errors, and cancels in-flight OkHttp calls when work is cancelled.
- Local persistence: `data/HistoryDatabase.kt` stores investigation metadata and result rows. `ui/ReportExporter.kt` renders TXT, CSV, JSON, and escaped HTML.
- Site definitions: `app/src/main/assets/data.json` is the upstream manifest snapshot. Network cleartext is disabled globally and enabled only for the seven legacy HTTP hosts currently in the manifest.

## Privacy and limitations

Search requests go directly from the device to each site's public endpoint. History remains in app-private Room storage. Export is user-initiated through the Storage Access Framework. There is no account, telemetry, upload service, proxy, authentication, CAPTCHA bypass, or access-control circumvention. Results are heuristic and never establish common identity.

## Validation

JVM tests use MockWebServer for message/status detection, regex skips, timeout errors, and independent usernames; export tests check escaping and report fields. The GitHub workflow builds the debug APK and archives test reports. A local Android SDK is required for a full APK build.
