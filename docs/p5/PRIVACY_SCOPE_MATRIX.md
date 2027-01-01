# P5-29 — Privacy policy per OAuth scope

One row per scope AIRI can request. `scripts/privacy_policy_gate.py` fails if a scope in the code is missing here.
"Release" = what a release build may request today. Handling is the same for all rows unless stated: the token is
encrypted on the device; AIRI's servers never keep it (Broker providers: only a short-lived sealed result, see policy).

| Provider | Scope | Why AIRI asks | Level | Release |
|---|---|---|---|---|
| Google | `https://www.googleapis.com/auth/calendar.events.owned.readonly` | read events on calendars you own, to answer/plan | read | yes (sensitivity unverified) |
| Google | `https://www.googleapis.com/auth/documents.readonly` | read Docs you ask about | read | yes (unverified) |
| Google | `https://www.googleapis.com/auth/spreadsheets.readonly` | read Sheets you ask about | read | yes (unverified) |
| Google | `https://www.googleapis.com/auth/contacts.readonly` | look up contacts you ask about | read | yes (unverified) |
| Google | `https://www.googleapis.com/auth/tasks.readonly` | read your task lists | read | yes (unverified) |
| Google | `https://www.googleapis.com/auth/meetings.space.readonly` | list Meet spaces and read-only meeting metadata | read | **no** (pending Google review, sensitivity unverified) |
| Google | `https://www.googleapis.com/auth/presentations.readonly` | read Slides decks you ask about | read | **no** (pending Google review, sensitivity unverified) |
| Google | `https://www.googleapis.com/auth/forms.body.readonly` | read Forms questions and structure you ask about | read | **no** (pending Google review, sensitivity unverified) |
| Google | `https://www.googleapis.com/auth/youtube.readonly` | read your YouTube subscriptions and playlists | read | **no** (pending Google review, sensitivity unverified) |
| Google | `https://www.googleapis.com/auth/analytics.readonly` | read Google Analytics reports you ask about | read | **no** (pending Google review, sensitivity unverified) |
| Google | `https://www.googleapis.com/auth/webmasters.readonly` | read Search Console performance metrics | read | **no** (pending Google review, sensitivity unverified) |
| Google | `https://www.googleapis.com/auth/classroom.courses.readonly` | list Classroom courses you participate in | read | **no** (pending Google review, sensitivity unverified) |
| Google | `https://www.googleapis.com/auth/drive.file` | open only files you pick | per file | no (picker not built) |
| Google | `https://www.googleapis.com/auth/gmail.readonly` | read mail | read, restricted | **no** (pending Google review) |
| Google | `https://www.googleapis.com/auth/drive.metadata.readonly` | list Drive file names | read, restricted | **no** (pending Google review) |
| Microsoft | `User.Read` | identify the signed-in account | read | yes |
| Microsoft | `Mail.ReadBasic` | list Outlook mail headers | read | yes |
| Microsoft | `Calendars.ReadBasic` | read basic calendar event details | read | yes |
| Microsoft | `Files.Read` | list OneDrive files | read | yes |
| Microsoft | `Team.ReadBasic.All` | list Teams you belong to (work accounts) | read | yes |
| Microsoft | `Tasks.Read` | read Microsoft To Do | read | yes |
| Microsoft | `Sites.Read.All` | read SharePoint sites | read | yes |
| Microsoft | `offline_access` | keep the connection without asking again | session | yes |
| Dropbox | `account_info.read` | identify the account | read | yes |
| Dropbox | `files.metadata.read` | list file names | read | yes |
| Dropbox | `files.content.read` | read files you ask about | read | yes |
| Box | `root_readonly` | read files | read | needs Broker |
| Slack | `channels:read` | list channels | read | needs client id |
| Slack | `users:read` | list people | read | needs client id |
| Linear | `read` | read issues | read | needs client id |
| GitLab | `read_api` | read issues/projects | read | needs client id |
| GitLab | `read_user` | identify the account | read | needs client id |
| Airtable | `schema.bases:read` | list bases | read | needs client id |
| Discord | `identify` | identify the account | read | needs client id |
| Discord | `guilds` | list servers you belong to | read | needs client id |
| Todoist | `data:read` | read tasks/projects | read | needs Broker |
| GitHub (App) | fine-grained app permissions (no scopes) | read repositories you choose | read, enforced in AIRI | needs client id |
| Zoom | scopes come from the app registration | list upcoming meetings | read | needs client id |

Write scopes are requested only if the user chooses "read and write" for that connector and approves each action.
