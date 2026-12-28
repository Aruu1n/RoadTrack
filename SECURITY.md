# Security policy

## Reporting a problem

If you find a security problem in RoadTrack, please **don't open a public issue**. Report it
privately instead:

1. Go to the repository's **Security** tab.
2. Click **Report a vulnerability**.

Please include what you found, how to reproduce it, and which version or commit you used.
I'll reply as soon as I can, usually within a week. RoadTrack is a hobby project, so there's
no bug bounty, but I'll credit you in the fix if you'd like.

## Supported versions

Only the latest code on the `main` branch gets fixes. Please check that a problem still
happens there before reporting it.

## What counts

Things like:

- Personal data (location, messages, contacts, call details) leaving the phone when it
  shouldn't
- Another app being able to control RoadTrack or read what it shows
- Code that runs when it shouldn't, for example from a crafted map file, route or voice model

Wrong directions, speed limits or arrival times are bugs, not security problems. Open a normal
issue for those.

## Contributions

All changes go through pull requests and are read in full before merging. Changes to the build
files (`build.gradle`, `settings.gradle`, the `gradle/` folder) or new binary files get extra
checking, since they run when the app is built.
