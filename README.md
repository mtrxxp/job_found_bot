# Job Bot

A personal job-search assistant for a junior Java backend developer in Warsaw. It collects vacancies from several
sources, filters them in English and Polish, scores each one against my resume with a **local LLM** (Ollama + Qwen),
writes a **tailored one-page CV (PDF)** for the good matches, and sends both to **Telegram**. I review the message and
send the application myself: the bot never applies for anything.

Built with Java 21, Spring Boot 3.5, Spring AI, PostgreSQL, Docker and Ollama.

```
sources ──► first filter ──► dedupe ──► page details ──► second filter ──► LLM score ──► tailored CV ──► Telegram
 NoFluffJobs   Java +         URL and     full text,       real level       1-10, reason,   summary, key     message
 JustJoin      junior or      company +   level, city      from the page    missing skills  skills, order    + PDF
 Jooble        Java Developer title
 e-mail alerts + Warsaw/remote
```

## Features

- **Several sources, one pipeline.** NoFluffJobs (public RSS plus the vacancy page), JustJoin.it (JSON-LD that the
  pages embed), Jooble (official API) and job-alert e-mails (Pracuj.pl, robota.ua, LinkedIn) read over IMAP.
  Each source fails independently, so one broken site does not stop the run.
- **Bilingual filter (EN + PL).** Java plus a junior-level word (`junior`, `trainee`, `młodszy`, `stażysta`, ...) or a
  plain "Java Developer" title, in Warsaw or remote. Senior, lead and similar titles are dropped. Diacritics are ignored
  (`młodszy` equals `mlodszy`) and words are matched whole (`java` does not match `javascript`). When a site knows the
  exact level, that level wins over the title.
- **Deduplication.** By URL and by a normalized `company + title` key, so the same job on two sites or reposted twice is
  sent once.
- **Cheap checks before the model.** Required years of experience above `jobs.prefilter.max-years`, a required foreign
  language (English, Polish, Ukrainian and Russian are never a reason), and a salary below `jobs.prefilter.min-salary-pln`
  reject a vacancy without a model call; a text that is silent or unclear always goes on. For the sites listed in
  `jobs.liveness-hosts` the vacancy page is opened once more before the review, and a closed one (404/410 or a closure
  notice) is dropped. Pages of services that are read only through e-mail alerts are never opened. Salary ranges found in
  the text are shown in the Telegram message.
- **LLM review.** The local model returns a score from 1 to 10, a short reason (in Russian, because that is the language
  I read) and the technologies the posting asks for that my resume lacks. Only vacancies at or above `jobs.min-score`
  go to Telegram.
- **Free-form CV tailoring.** The local model writes a new 5-sentence summary for each posting (the work at the employers, the own project and the
  experience) and a cover letter in the language of the posting (sent as a separate message; the summary itself only lives in
  the PDF), and may add
  skills. Each vacancy gets a different opening, and earlier summaries are shown to the model so it does not repeat
  them. Skills it added are listed in the Telegram message. **Nothing it writes is verified** (see below).
- **Status buttons and statistics.** Under every vacancy there are buttons (applied, skipped, interview, refused, offer).
  The bot reads the presses while it runs (it only makes outgoing requests, no webhook; Telegram keeps unread events for
  24 hours, so the hours when the machine is off are covered). On Sundays the daily run ends with the same statistics as a weekly digest. `/stats` answers with the funnel (applied, interviews,
  conversion), results by score and source, and the skills that were missing most often in the last 30 days. Only
  the configured chat can press the buttons.
- **Telegram delivery.** One message (title, score, reason, missing skills, tailored summary, link) plus the PDF.
- **Scheduling.** A cron job runs once a day (18:00 Europe/Warsaw by default).
- **Containerized.** `docker-compose.prod.yml` starts the bot, PostgreSQL and Ollama (it downloads the model on first
  start). Nothing is published to the network.

## Tech stack

Java 21 · Spring Boot 3.5 · Spring AI (Ollama) · Spring Data JPA / Hibernate · PostgreSQL 16 · Jsoup · Rome (RSS) ·
OpenHTMLToPDF · Jakarta Mail (IMAP) · JUnit 5 · Docker / Docker Compose · GitHub Actions

## Project layout

```
src/main/java/dev/jobbot/
├── JobScheduler.java        cron entry point: collect -> filter -> review -> tailor -> notify
├── stats/JobStats           the text of /stats
├── source/                  JobSource and its implementations
│   ├── RssJobSource, NoFluffRssSource     RSS list + vacancy page details
│   ├── JustJoinSource                     list and details from embedded JSON-LD
│   ├── JoobleSource                       official REST API
│   └── EmailAlertSource, MailCheck        job-alert e-mails over IMAP (read-only), diagnostics
├── filter/JobFilter         bilingual rules, configured in application.yml
├── storage/                 JobEntity, JobRepository, DedupeKey (company + title)
├── llm/                     JobReviewer (score), Review, ModelComparison (compare models on real postings)
├── cv/                      MasterResume, CvTailor, CvRenderer (PDF), CvDemo
└── notify/                  TelegramNotifier (messages, buttons), TelegramUpdates (button presses, /stats)
```

## The CV is not fact-checked

The model writes the summary, the cover letter and the added skills freely. It can invent skills, tasks or
numbers, so **read the whole PDF before sending it** and delete what is not true. Name, contacts, employers, dates, education and
the experience bullets are taken from the master resume and cannot be changed by the model (the bullets are only
reordered by relevance). If the model gives no usable answer, the
CV is built from the master with the skills and bullets reordered by relevance.

## Quick start (local)

Requirements: JDK 21, Maven 3.9+, Docker, [Ollama](https://ollama.com), a Telegram bot from `@BotFather` and your chat id.

```bash
# 1. model
ollama pull qwen3:8b

# 2. configuration (secrets stay out of Git)
cp .env.example .env                                    # fill in TELEGRAM_TOKEN, TELEGRAM_CHAT_ID, ...
cp data/master-resume.example.yml data/master-resume.yml    # replace with your own resume

# 3. database (development compose publishes it on port 5433)
docker compose up -d db

# 4. run (load .env into your shell or IDE run configuration first)
set -a; source .env; set +a
export DB_URL=jdbc:postgresql://localhost:5433/jobbot
export JOBS_RUN_ON_START=true        # run once right away instead of waiting for 18:00
mvn spring-boot:run
```

The Telegram chat id is the `chat.id` in `https://api.telegram.org/bot<TOKEN>/getUpdates` after you send `/start` to
your bot. Without a Telegram token the bot prints messages to the console and saves PDFs to `./out`.

### Useful run modes

| Profile | What it does |
|---|---|
| (default) | the scheduled bot |
| `compare` | scores real postings with several models (`compare.models`) and writes `out/compare.md` |
| `cvdemo` | builds tailored PDFs for a few real postings into `out/`; no database writes, no Telegram |
| `mailcheck` | shows what the bot sees in the alert mailbox and what it parses; no database needed |

Activate with `SPRING_PROFILES_ACTIVE=cvdemo` (and so on).

## Configuration

Everything is in `src/main/resources/application.yml`; secrets come from environment variables.

| Variable | Purpose | Default |
|---|---|---|
| `TELEGRAM_TOKEN`, `TELEGRAM_CHAT_ID` | Telegram delivery (console output when empty) | empty |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | PostgreSQL | `localhost:5432`, `jobbot` |
| `OLLAMA_URL`, `OLLAMA_MODEL` | Ollama endpoint and model | `http://localhost:11434`, `qwen3:8b` |
| `LLM_TIMEOUT_MINUTES` | wait for one model answer | `10` (`40` in the production compose) |
| `LLM_THINKING_REVIEW`, `LLM_THINKING_TAILOR` | Qwen3 reasoning before the score / before the CV text | `false` / `true` |
| `JOOBLE_API_KEY` | enables the Jooble source | empty (off) |
| `IMAP_HOST`, `IMAP_USER`, `IMAP_PASSWORD`, `IMAP_FOLDER` | enables the e-mail alert source | Gmail host, empty user (off), `INBOX` |
| `JOBS_RUN_ON_START` | run one cycle right after start | `false` |

Notable `jobs.*` settings: `cron` and `zone` (schedule), `min-score` (Telegram threshold), `rss-sources`, `justjoin`
(list pages with level and city filters in the URL), `jooble.queries`, `email.alerts` (sender and link pattern per
service) and the `filter` word lists for technology, level, accepted titles, excluded levels and locations.

Your resume lives in `data/master-resume.yml` (ignored by Git). The same file may hold a private `cv:` block
(`summary-avoid` words and a free-text `summary-focus` for the summary, see the example file). `data/master-resume.example.yml` shows the format. The
model starts from the facts in this file but may go beyond them.

## Tests

```bash
mvn verify                                   # unit tests: no database, no Ollama, no network
mvn test -Dlive=true -Dtest=LiveSourcesTest  # optional: real requests to the sources (no DB, no LLM)
```

The unit tests cover the bilingual filter, deduplication keys, CV tailoring, the PDF renderer, source parsers
(JustJoin JSON-LD, Jooble, alert e-mails) and the real `application.yml` (schedule, filter words, link patterns).
GitHub Actions runs `mvn verify` on every push.

## Deployment

`docker-compose.prod.yml` runs the bot, PostgreSQL and Ollama together. The model is pulled on first start and kept in a
volume, and nothing is published to the network (the bot only makes outgoing requests).

Server: Ubuntu or Debian with Docker, about 16 GB of RAM and 4+ vCPU for `qwen3:8b` (with 8 GB use `OLLAMA_MODEL=qwen3:4b`).

```bash
# on the server: put the project, your .env and data/master-resume.yml next to docker-compose.prod.yml, then
docker compose -f docker-compose.prod.yml up -d --build
docker compose -f docker-compose.prod.yml logs -f ollama-pull     # first start: model download (about 5 GB)

# optional one-off run right away instead of waiting for the cron time
echo 'JOBS_RUN_ON_START=true' >> .env && docker compose -f docker-compose.prod.yml up -d app
```

Set a strong `DB_PASSWORD` in the server's `.env` and keep it readable only by you (`chmod 600 .env`). Before paying for a
server, check from it that the sources answer (a `curl` to the RSS and list URLs: datacenter addresses are sometimes
blocked). I run it on a cloud VM that is switched on only around the daily run (a start/stop schedule from 17:40 to
20:30), which keeps the cost low.

Performance note: on a CPU-only server (8 vCPU) `qwen3:8b` generates about 5 tokens per second. Qwen3's thinking mode is
**off for the score** (about a minute per vacancy) and **on for the CV text and the cover letter** (better writing, but
1000+ reasoning tokens: roughly 10-15 minutes per vacancy that reaches Telegram). `LLM_THINKING_TAILOR=false` makes the
text step several times faster; `LLM_THINKING_REVIEW=true` turns reasoning on for the score as well. The length of thinking
plus answer is capped, so a runaway generation cannot block the run, and the VM schedule must leave enough time for a day's
vacancies.

## Responsible use

This is a personal tool, not a scraping service. Please read this before pointing it at any site:

- Sites have their own terms. Several Polish job boards restrict copying or downloading their content (for example
  Pracuj.pl, solid.jobs and bulldogjob.pl do in their terms). **You are responsible for checking the terms of every
  source you enable.** I checked `robots.txt` and the terms for some sites, not for all of them.
- For Pracuj.pl, robota.ua and LinkedIn this project does not fetch the sites at all. It only reads the job-alert
  e-mails that those services send to **your own** mailbox (IMAP, read-only; use a dedicated mailbox).
- It never bypasses bot protection or CAPTCHAs, identifies itself with an honest `User-Agent`, pauses between
  requests, makes one run per day and opens a vacancy page only when the vacancy is new.
- Do not publish vacancy data or generated CVs, and do not use the bot to apply automatically.
- Your resume, `.env` and `data/` are excluded from Git on purpose. Never commit them.

## Limitations

- Qwen on a CPU is slow, and a small model can still write mediocre text. Its text is not checked for truth.
- The alert-mail link patterns for robota.ua and LinkedIn were written without a sample e-mail; check them with the
  `mailcheck` profile on your own mail.
- Jooble's index with a free key is mostly non-Polish and returns few Warsaw junior roles.
- No web interface: everything is configured in YAML and read in Telegram.
- Telegram messages and the model's "reason" text are in Russian, because that is the language I read them in. To switch,
  change the labels in `JobScheduler.message()` and the instruction in the `JobReviewer` prompt. Code comments, logs and
  documentation are in English.
