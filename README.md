<div align="center">

<img src="frontend/public/prismaxi-logo.svg" alt="PrismaXI logo" width="132">

# PrismaXI

**Premier League statistics, fantasy football, minigames and live match alerts for Vietnamese fans.**

[**Live demo → prismaxi.vercel.app**](https://prismaxi.vercel.app)

![Java 21](https://img.shields.io/badge/Java-21-e76f00?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot 4.1](https://img.shields.io/badge/Spring_Boot-4.1-6db33f?style=flat-square&logo=springboot&logoColor=white)
![React 19](https://img.shields.io/badge/React-19-149eca?style=flat-square&logo=react&logoColor=white)
![Vite 8](https://img.shields.io/badge/Vite-8-646cff?style=flat-square&logo=vite&logoColor=white)
![TiDB Cloud](https://img.shields.io/badge/TiDB_Cloud-MySQL_compatible-d6001c?style=flat-square)

</div>

![PrismaXI home page](docs/images/home.png)

PrismaXI is a full-stack web application covering the 2026/27 Premier League season: 20 clubs, more than 580 players and per-match statistics for every completed round. The backend is a Spring Boot REST API over plain SQL, the frontend is a React single-page app, and both run in production. The interface is in Vietnamese.

The first request after a quiet period can take up to a minute, because the backend runs on a free hosting plan.

## Features

| Feature | What it does |
| --- | --- |
| **Match centre** | Fixtures, results, line-ups on a pitch, scorers and player ratings for each match |
| **Live scores** | Scores refreshed every 30 seconds and streamed to the browser with Server-Sent Events |
| **Clubs and players** | Club pages, league table, top scorers, player profiles with match-by-match form |
| **Fantasy XI** | Pick 11 players within a total rating cap before each deadline; scoring and leaderboard per round |
| **Team of the week** | Best and worst XI of each round, computed from ratings and playing positions |
| **Community ratings** | Fans rate players after a match, lock their scores, then compare with everyone else |
| **Minigames** | Five football games, including a daily player Wordle and a 3×3 club/nationality grid |
| **Match alerts** | Web Push for kick-off, goals with scorers, red cards and full time. In production trial, not yet visible to users |

<table>
  <tr>
    <td width="50%"><img src="docs/images/match-lineup.png" alt="Line-ups and player ratings on a pitch"><br><sub><b>Match line-ups</b> with ratings, goals, assists and cards</sub></td>
    <td width="50%"><img src="docs/images/player-profile.png" alt="Player profile with season form"><br><sub><b>Player profile</b> with form across the season</sub></td>
  </tr>
  <tr>
    <td><img src="docs/images/team-of-the-week.png" alt="Team of the week"><br><sub><b>Team of the week</b>, computed for each round</sub></td>
    <td><img src="docs/images/community-ratings.png" alt="Community player ratings"><br><sub><b>Community ratings</b>: score each player, then lock the ballot</sub></td>
  </tr>
  <tr>
    <td><img src="docs/images/standings.png" alt="League table"><br><sub><b>League table</b> with recent form</sub></td>
    <td><img src="docs/images/minigames.png" alt="Minigames"><br><sub><b>Minigames</b> with daily challenges</sub></td>
  </tr>
</table>

## Architecture

```mermaid
flowchart LR
    U["Browser<br/>React SPA + service worker"] -->|HTTPS| V["Vercel<br/>static files, /api proxy"]
    V --> B["Render<br/>Spring Boot API"]
    B -->|JDBC| D[("TiDB Cloud<br/>MySQL-compatible")]
    B -->|SSE| U
    B -->|Web Push| P["Browser push services"] --> U
    F["football-data.org<br/>fixtures, table"] --> B
    L["Fantasy Premier League API<br/>live scores, player stats"] --> B
```

| Layer | Technology |
| --- | --- |
| Backend | Java 21, Spring Boot 4.1, Spring JDBC, Spring Security, Spring Session, OAuth2 / OpenID Connect |
| Frontend | React 19, Vite 8, JavaScript, CSS, service worker |
| Database | TiDB Cloud in production, H2 for local development and tests |
| Hosting | Vercel (frontend), Render with Docker (backend) |
| Testing | JUnit 5 and Spring Boot Test, Node.js test runner |

## Engineering highlights

**Match alerts that do not repeat or contradict themselves.** Match state is stored with a sequence number, and each change commits in the same transaction as the event it creates, so a restart or two running instances cannot announce a goal twice. A cancelled goal is announced only after two separate data fetches agree. Deliveries sit in a database queue with leases and retries, and an older alert never replaces a newer one. In a local simulation, 1,000 devices received 5,000 notifications with no duplicates.

**Web Push without a third-party library.** Payload encryption (RFC 8291) and VAPID signing (RFC 8292) use only the JDK, and are tested against the example values published in RFC 8291. Push endpoints are checked against an allowlist to prevent server-side request forgery.

**Accounts and security.** Email and Google sign-in, server-side sessions, CSRF protection, and rate limiting. Guest identifiers are random values that reach the database only as HMAC hashes. Production API traffic passes through a proxy check before reaching sensitive endpoints.

**Repeatable data imports.** Statistics from several sources are matched to one player record and imported by commands that can be run twice without changing the result. Imports are rehearsed on H2 before production, and totals are checked against the source.

**Automated tests.** 814 backend and 330 frontend tests (December 2026), covering concurrency, time zones, permission rules and failure cases.

<p align="center">
  <img src="docs/images/notifications-mobile.png" alt="Notification inbox on a phone" width="300"><br>
  <sub>Notification inbox on a phone, shown with sample data</sub>
</p>

## Run locally

Requirements: JDK 21 and Node.js 20.19+ or 22.12+.

```bash
git clone https://github.com/cuongdola7d-afk/EPL---PERSONAL.git
cd EPL---PERSONAL

# Terminal 1: API on http://localhost:8080
cd backend
./mvnw spring-boot:run        # Windows: .\mvnw.cmd spring-boot:run

# Terminal 2: web app on http://localhost:5173
cd frontend
npm ci
npm run dev
```

The backend uses a local H2 file by default and needs no cloud account. A new database starts empty. To load a small reviewed data set for the player guessing game, start the backend with the [`minigame-local` profile](docs/player-guess-minigame-local-data.md).

```bash
cd backend && ./mvnw test     # backend tests
cd frontend && npm test       # frontend tests
```

## API examples

Base URL: `https://prismaxi.vercel.app`

| Endpoint | Returns |
| --- | --- |
| [`GET /api/standings?season=2026`](https://prismaxi.vercel.app/api/standings?season=2026) | League table |
| [`GET /api/players?season=2026`](https://prismaxi.vercel.app/api/players?season=2026) | Players with season totals |
| [`GET /api/matches?season=2026&matchweek=16`](https://prismaxi.vercel.app/api/matches?season=2026&matchweek=16) | Matches of one round |
| `GET /api/matches/{id}/details` | Line-ups and player statistics |
| `GET /api/live/stream` | Live score stream (SSE) |

## Project structure

```text
backend/
  src/main/java/com/premierhub/   API, services, SQL repositories, scheduled jobs, importers
  src/test/                       Unit and integration tests
  sql/                            Production migrations and pre-flight checks
  data/                           Imported match data and its sources, by round
frontend/
  src/                            React components, hooks, API clients and their tests
  public/                         Service worker, web app manifest, icons
docs/                             Feature, data and operations documentation (Vietnamese)
```

Start with the [documentation index](docs/README.md) or the [development guide](docs/DEVELOPMENT.md).

## Roadmap

- Release match alerts after a full round of production checks
- Let the database idle outside match hours and cache public pages, then publish load-test results
- Fantasy deadline reminders

## Data sources

Fixtures and the league table come from [football-data.org](https://www.football-data.org/), and match statistics from the Fantasy Premier League API. Player ratings are from SofaScore and overall ratings from EA SPORTS FC. PrismaXI is a non-commercial learning project and is not affiliated with the Premier League, its clubs or these providers.

## Author

**cuongdola7d-afk**, IT student

[cuongdola7d@gmail.com](mailto:cuongdola7d@gmail.com) · [GitHub](https://github.com/cuongdola7d-afk)
