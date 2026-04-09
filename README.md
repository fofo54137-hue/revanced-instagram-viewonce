# Instagram View-Once Patcher

Patch Instagram so that **view-once photos and videos become permanent** — you can view them as many times as you want and save them normally.

The build also includes the **Hide ads** patch from ReVanced.

Everything runs inside Docker. The Instagram APK is downloaded automatically.

## What you need

- **Docker** installed and running ([Get Docker](https://docs.docker.com/get-docker/))
- **A GitHub account** (free)

## Setup

### 1. Get a GitHub token

1. Go to https://github.com/settings/tokens
2. Click **Generate new token (classic)**
3. Check only **read:packages**
4. Copy the token

### 2. Configure

```bash
cp .env.example .env
```

Open `.env` and put your GitHub username and the token:

```
GITHUB_PACKAGES_USERNAME=your_github_username
GITHUB_PACKAGES_PASSWORD=ghp_xxxxxxxxxxxxxxxxxxxx
```

## Build

```bash
docker compose up --build
```

The first time it takes a while. After that it's much faster.

When it's done, the patched APK is in `output/instagram-patched.apk`.

## Install

1. Send `output/instagram-patched.apk` to your phone
2. Uninstall the official Instagram
3. Install the patched APK
4. Done — view-once media now stays in chat and ads are removed

## What's included

| Patch | What it does |
|-------|-------------|
| **Persist view-once media** | View-once photos/videos become permanent and saveable |
| **Hide ads** | Removes ads from feed, stories and reels |