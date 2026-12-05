# PlotLine

PlotLine is an iPhone app for people going from college into the real world. Your first job usually means your first real budget, cooking for yourself, and keeping track of everything on your own. I wanted one app for all of it instead of five.

## What it does

- **Budget**: a quick quiz builds a budget from your income and city. You can link your bank (through Plaid) to track spending, and it finds subscriptions and recurring charges and tells you if you can afford something.
- **First job tools**: a take-home pay calculator, a debt planner, and commute costs based on local gas prices.
- **Investing**: a quiz that suggests a starter portfolio, a portfolio grade, plus a watchlist with news.
- **Nutrition**: log food by search, barcode, or a photo (AI reads it). It also does calorie and nutrition goals, meals, and grocery lists with price estimates.
- **Calendar**: events, reminders, importing from Google or Apple Calendar, and sharing your calendar with friends.
- **Goals**: weekly and long-term goals, with trophies as you hit them.
- **Friends**: a feed to share goals, comment, react, and share grocery lists.
- **Widgets and notifications**: budget and goals on your home screen, plus a weekly recap.

## How it's built

```mermaid
flowchart LR
    subgraph Phone
        App[iOS app<br/>SwiftUI]
        Widgets[Widgets]
    end

    App -->|HTTPS + login token| API
    Widgets --> API

    subgraph Fly.io
        API[Spring Boot backend<br/>Java 21]
    end

    API --> Neon[(Neon Postgres<br/>accounts)]
    API --> S3[(AWS S3<br/>app data)]
    API --> Photos[(AWS S3<br/>profile photos)]

    API --> Plaid[Plaid<br/>banks]
    API --> OpenAI[OpenAI<br/>receipts, food photos, plans]
    API --> Twilio[Twilio<br/>text codes]
    API --> Apple[Apple<br/>sign in, App Store, push]
    API --> Google[Google<br/>sign in, calendar]
    API --> Data[USDA, NewsAPI, EIA<br/>food, news, gas prices]

    GH[GitHub Actions<br/>tests, weekly recap] --> API
```

- **iOS app** (`PlotLine/`): SwiftUI, with Sign in with Apple, Google Sign-In, Plaid Link, and StoreKit for memberships.
- **Backend** (`backend/`): Spring Boot on Fly.io. Accounts live in Neon Postgres. Everything else (budgets, food logs, goals, posts) is JSON in a private S3 bucket. Profile photos are the only public files and get their own bucket.
- **Security**: every request needs the app's API key and a login token, and users can only reach their own data or what friends shared with them. Bank tokens are encrypted, and there are rate limits on sign-in, texts, and AI.
- **CI**: GitHub Actions runs the backend and iOS tests on every PR and checks libraries for known vulnerabilities every week.

## Get it

PlotLine is available on the App Store for iPhone (US only), as a paid membership.
