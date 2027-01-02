# External Subtitle Authentication — Device Test Plan

## Purpose

Validate the external-subtitle authentication and routing path on a physical Android device after the signed APK is available. This is a manual acceptance plan; passing CI does not mean these device checks have run.

## Test setup

- Device: Android 16 phone (record exact model/build used).
- App: SMflix signed release APK built from the tested commit.
- Use only a provider and subtitle files that you own or are authorized to access.
- Prepare two distinct test credentials: one for the media stream and one for the subtitle endpoint. Never paste real credentials into screenshots, logs, or bug reports.
- Record app version, commit SHA, provider/add-on version, subtitle format, and outcome. Redact tokens, cookies, and private URLs.

## Acceptance matrix

| ID | Scenario | Expected result |
|---|---|---|
| SUB-01 | Subtitle endpoint requires its own Authorization header | Subtitle loads with subtitle credential; stream credential is not substituted. |
| SUB-02 | Subtitle endpoint requires its own Cookie and/or Referer | Subtitle loads when those provider-supplied headers are valid. |
| SUB-03 | Subtitle uses same-origin HTTP redirect | Subtitle request continues and its resource-scoped headers remain available. |
| SUB-04 | Subtitle redirects to a different origin | Sensitive Authorization, Cookie, and Referer headers are not forwarded to the new origin. |
| SUB-05 | Provider supplies only invalid/forbidden subtitle headers | Request does not fall back to stream credentials; subtitle fails closed. |
| SUB-06 | Provider supplies no subtitle-specific headers | Existing compatible stream-header behavior is retained, subject to redirect sanitization. |
| SUB-07 | SRT, VTT, TTML/XML, and ASS/SSA subtitle formats | Each declared/suffix-detectable format is recognized and rendered correctly when supported by Media3/device. |
| SUB-08 | Extensionless signed subtitle URL with declared MIME type | Declared supported MIME type is used. |
| SUB-09 | Auto, Off, and explicit subtitle selection | Auto follows the stream/provider default; Off disables text; explicit language selection chooses the matching track. |
| SUB-10 | Switch between two subtitle tracks during playback | Playback continues and the selected subtitle changes without stale selection overriding the user's choice. |
| SUB-11 | Seek, pause/resume, and reopen playback with subtitles enabled | Subtitle timing remains aligned and playback remains stable. |
| SUB-12 | Subtitle endpoint unavailable or returns an error | Playback remains usable; failure is contained to the subtitle request and no credentials are exposed. |

## Execution record

For each test, record **Pass / Fail / Blocked**, the app version, and a short redacted note. A test is **Blocked** if no authorized test provider/fixture or signed APK is available.

| ID | Result | Notes |
|---|---|---|
| SUB-01 | Not run | |
| SUB-02 | Not run | |
| SUB-03 | Not run | |
| SUB-04 | Not run | |
| SUB-05 | Not run | |
| SUB-06 | Not run | |
| SUB-07 | Not run | |
| SUB-08 | Not run | |
| SUB-09 | Not run | |
| SUB-10 | Not run | |
| SUB-11 | Not run | |
| SUB-12 | Not run | |

## Release gate

Do not mark external-subtitle device validation complete until the signed APK is installed and the applicable matrix rows have been executed on a physical device. Do not include secrets or unredacted provider URLs in the report.
