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
 Jooble        Java Developer title                                                          (checked by
 e-mail alerts + Warsaw/remote                                                               a guard)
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
- **LLM review.** The local model returns a score from 1 to 10, a short reason (in Russian, because that is the language
  I read) and the technologies the posting asks for that my resume lacks. Only vacancies at or above `jobs.min-score`
  go to Telegram.
- **CV tailoring with flagged additions.** The model rewrites the summary, picks key skills and reorders or rewords
  experience bullets for the posting. It may also add a few skills the posting names (soft skills, general practices,
  closely related technologies); every addition is listed in the Telegram message so I can check that it is true.
  Core requirements far from my stack stay in "missing". A code-level guard rejects invented numbers, seniority claims
  and anything that is not declared (see below). If all attempts are rejected, the CV is built from the master with a
  deterministic reorder.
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
├── source/                  JobSource and its implementations
│   ├── RssJobSource, NoFluffRssSource     RSS list + vacancy page details
│   ├── JustJoinSource                     list and details from embedded JSON-LD
│   ├── JoobleSource                       official REST API
│   └── EmailAlertSource, MailCheck        job-alert e-mails over IMAP (read-only), diagnostics
├── filter/JobFilter         bilingual rules, configured in application.yml
├── storage/                 JobEntity, JobRepository, DedupeKey (company + title)
├── llm/                     JobReviewer (score), Review, ModelComparison (compare models on real postings)
├── cv/                      MasterResume, CvTailor, TailoringGuard, CvRenderer (PDF), CvDemo
└── notify/TelegramNotifier  sendMessage + sendDocument
```

## How the CV guard works

A small model that is asked to "tailor" a resume will happily invent things: in my first tests Qwen added
"microservice architecture" and "commercial experience" that were nowhere in my resume. I also want the CV to mention
what a posting asks for when I really know it but did not write it down. So the guard has two layers, and I read every CV
before sending it.

**Always strict** (checked by `TailoringGuard`):

1. numbers (months, years, counts) that are not in the master resume, so experience cannot grow;
2. seniority and exaggeration words (`senior`, `expert`, `commercial`, `scalable`, `production-grade`, ...: the `!`
   entries of `tech-lexicon.txt`);
3. experience bullets: they describe work at named employers, so they may only be reordered or reworded, never extended;
4. a summary that is almost identical to the master (the model just copied it).

**Flexible, but flagged**: the model may add up to 6 skills to `addedSkills` when the posting itself names them and
they are soft skills, general practices (agile, microservices architecture) or technologies closely related to my stack.
Each addition is checked (named in the posting, not already in the resume, no digits or seniority words) and may then
appear in the summary and in a separate "Additional skills" group of the PDF. Anything else from the technology
lexicon, and any other word copied from the posting, is still rejected. The Telegram message lists the added skills
("check that this is true") and, separately, the posting's requirements that stayed missing.

Rejected answers are retried (up to 3 times, with a hint and a higher temperature); after that the CV falls back to the
master resume with the skills and bullets reordered by relevance. The guard is word-based and not a proof of
truthfulness, which is why every CV is reviewed by a human.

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
| `LLM_TIMEOUT_MINUTES` | wait for one model answer | `10` (`15` in the production compose) |
| `JOOBLE_API_KEY` | enables the Jooble source | empty (off) |
| `IMAP_HOST`, `IMAP_USER`, `IMAP_PASSWORD`, `IMAP_FOLDER` | enables the e-mail alert source | Gmail host, empty user (off), `INBOX` |
| `JOBS_RUN_ON_START` | run one cycle right after start | `false` |

Notable `jobs.*` settings: `cron` and `zone` (schedule), `min-score` (Telegram threshold), `rss-sources`, `justjoin`
(list pages with level and city filters in the URL), `jooble.queries`, `email.alerts` (sender and link pattern per
service) and the `filter` word lists for technology, level, accepted titles, excluded levels and locations.

Your resume lives in `data/master-resume.yml` (ignored by Git). `data/master-resume.example.yml` shows the format. Only
facts from this file can appear on a generated CV.

## Tests

```bash
mvn verify                                   # unit tests: no database, no Ollama, no network
mvn test -Dlive=true -Dtest=LiveSourcesTest  # optional: real requests to the sources (no DB, no LLM)
```

The unit tests cover the bilingual filter, deduplication keys, the CV guard, the PDF renderer, source parsers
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
switched off (`think: false`, a regression test checks the request): with it on, one answer costs 1000+ reasoning tokens,
that is minutes per call. The length of each answer is also capped, so a runaway generation cannot block the run.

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

- Qwen on a CPU is slow, and a small model can still write mediocre text. The guard prevents invented facts, not weak
  wording.
- The alert-mail link patterns for robota.ua and LinkedIn were written without a sample e-mail; check them with the
  `mailcheck` profile on your own mail.
- Jooble's index with a free key is mostly non-Polish and returns few Warsaw junior roles.
- No web interface: everything is configured in YAML and read in Telegram.
- Telegram messages and the model's "reason" text are in Russian, because that is the language I read them in. To switch,
  change the labels in `JobScheduler.message()` and the instruction in the `JobReviewer` prompt. Code comments, logs and
  documentation are in English.
