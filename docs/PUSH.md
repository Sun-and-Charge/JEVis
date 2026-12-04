# Push messages to the Sun and Charge app (R10)

The mobile app (SunandChargeApp, Android now, iOS later) gets push messages for reading rounds and alarms. The web
service sends them through **Firebase Cloud Messaging (FCM)** with a minimal payload; the services (JENotifier,
JEAlarm) ask the web service to send. User decisions 2026-12-04: FCM, minimal payload, triggers like the mails plus
alarms plus a daily summary, a meter in overlapping reading rounds only warns.

## Privacy: what leaves the server

FCM (Google) transports the messages, on iOS via Apple's APNs. A message contains only:

- title and text in the language of the device: kind of the event, the name of the reading round or alarm
  configuration, counts and a due date (e.g. "Ablesung fällig" / "Rundgang Nord: 12 Zähler bis 05.12.2026");
- `data`: `type` and the object id (`id`), so the app can open the right screen.

The device id is the **Firebase Installation ID** (FID) of the app installation: firebase-messaging 25.1 (June 2026)
deprecated the FCM registration token (`getToken`/`onNewToken`) in favour of `register()`/`onRegistered(fid)`, and the
HTTP v1 API deprecated `message.token` in favour of `message.fid`. The server sends to `fid` for installation ids (22
characters base64url, first character c-f) and to `token` for anything else, so an older app build with a token keeps
working.

No meter numbers, values, readings, user names or addresses. The device id (Firebase Installation ID, opaque) is
stored on the server with the user, platform, language and app version. The privacy policy of the app names FCM as processor.

## Configuration

- **Firebase project** (once, by the operator of the app): Android app `com.sunandcharge.app` (later the iOS app with
  an APNs key), "Cloud Messaging API (V1)" and "Firebase Installations API" enabled (new projects have both; a restricted Android API key must allow both); a **service account** with only the role "Firebase Cloud Messaging
  API Admin"; its JSON key file is the server's credential.
- **Web service**: `webservice.push.fcm.credentials` in `jevis-services.xml` (or the config file the web service
  reads) = path to the service account JSON, e.g. `/etc/jevis/fcm-service-account.json` (readable by the service user
  only, never in the repo). Empty or missing file = push is off: tokens are still stored, sending answers
  `configured: false`, mails are unaffected.
- The app's Firebase client settings (`firebase.properties` in the app repo, not secret but not committed) belong
  to the same project. All servers that the published app talks to need a key of this project.
- **Database**: table `push_token` (migration `V17__Push_Tokens.sql`, `cd mysqldb && mvn process-resources flyway:migrate`). Without the
  table the push endpoints answer `503` and the services go on without push.

## Endpoints

All below `JEWebService/v1/web/push`, logged-in users (token or API key).

### `PUT /web/push/token` — register a device

Body `{"token": "<installation id or fcm token>", "platform": "ANDROID" | "IOS", "locale": "de" | "en", "appVersion": "1.2 (4)"}`.
Stores or updates the token for the current user (a token known for another user moves to this user: the device
logged in with another account). At most 20 tokens per user; the oldest (by last seen) are dropped. Answer
`{"configured": true|false}`. `400` for a missing token (> 512 or non-ASCII characters) or an unknown platform.
The app sends it after login, on app start and when FCM gives a new token.

### `DELETE /web/push/token?token=<fcm token>` — unregister

Removes the token of the current user (logout in the app, push switched off). `204`, also if unknown.

### `GET /web/push/status`

`{"configured": bool, "devices": <tokens of the current user>}`.

### `POST /web/push/send` — services only (Sys Admin)

Body:

```json
{"to": [<user or group ids>], "kind": "READING_ORDER", "id": 4711,
 "params": {"name": "Rundgang Nord", "count": 12, "due": "2026-12-05"}}
```

| kind | sent by | params | title (de) / text (de) |
|---|---|---|---|
| `READING_ORDER` | JENotifier, due date of a round, to the readers | name, count, due | "Ablesung fällig" / "{name}: {count} Zähler bis {due}" |
| `READING_REMINDER` | JENotifier, "Reminder Days" after the due date | name, count, due | "Erinnerung: Ablesung offen" / "{name}: {count} Zähler seit {due} offen" |
| `READING_ESCALATION` | JENotifier, "Escalation Days" after, to the supervisor | name, count, due | "Ablesung überfällig" / "{name}: {count} Zähler seit {due} nicht abgelesen" |
| `ALARM` | JEAlarm, with the alarm mail, to "Recipient Users/Groups" of the notification | name, count | "Alarm: {name}" / "{count} neue Alarme" |
| `OUTAGE` | JEAlarm, with an outage mail | name, subject | "Datenausfall: {name}" / "{subject}" |
| `ALARM_SUMMARY` | JEAlarm, with the daily summary mail | name | "Tageszusammenfassung Alarme" / "{name}" |

Groups are expanded to their members (users with a member relationship); users without a device are skipped. Each
device gets the text in its own language (`de`, otherwise `en`). Tokens FCM reports as unregistered or invalid are
deleted. Answer `{"configured": bool, "users": <users with devices>, "devices": n, "sent": n, "failed": n}`.
`403` for other users.

### `POST /web/push/reading-summary` — services only (Sys Admin)

The daily summary for readers: for every user with a device who reads at least one enabled round (directly or by a
group) with open meters, one message "Ablesungen: {due} fällig, {late} überfällig" (`type` `READING_SUMMARY`) —
`due` = open meters of rounds in state OPEN, `late` = of rounds LATE or ESCALATED. At most once per user and day
(day in the server's time zone; column `summary_day`). The JENotifier calls it in each cycle from 07:00 on. Answer like
`send` plus `"skipped": <users already notified today>`.

## Services

- **JENotifier** (`ReadingRoundMailProcessor`): when a round's order, reminder or escalation is pending, the mail is
  sent as before and the push with it. If the mail could not be sent, neither is the push (both are retried in the
  next cycle). A round whose readers have no e-mail address but a device counts as notified when the push reached at
  least one device. From 07:00 it calls `reading-summary` once per cycle.
- **JEAlarm**: alarm mails, outage mails and the daily alarm summary also go as push to the users and groups of the
  notification ("Recipient Users", "Recipient Groups"); plain mail addresses of the notification get no push.
- Push failures never stop a mail or a cycle; they are logged.

## App (SunandChargeApp)

- Registers the token after login and on start (`PUT /web/push/token`), removes it on logout.
- Notification channels "Ablesungen" and "Alarme" (Android 13+: asks for the notification permission once, after
  login). A tap on a reading message opens the due list, on an alarm the app's start screen.
- The local daily reminder at 07:00 keeps reporting readings not yet sent (outbox); due meters come from the server's
  summary while the token is registered.

## Reading rounds: meter in several rounds

The round editor (web app) warns when a meter of the round is also in another enabled round of the same site
("Auch in Rundgang Süd"); saving is allowed (user decision 2026-12-04).
