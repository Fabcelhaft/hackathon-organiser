# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Changed

- CI: pin all GitHub Actions to full commit SHAs (version kept in trailing comment); add Dependabot config for `github-actions` and `maven`.

- Spring Boot 4.1.1 → 4.2.1 (brings Spring Framework 7.1).
- commonmark, commonmark-ext-autolink, commonmark-ext-gfm-tables 0.24.0 → 0.33.0.
- owasp-java-html-sanitizer 20260101.1 → 20261110.1.
- Playwright (test scope) 1.64.0 → 1.66.1.
- axe-core Playwright (test scope) 4.10.1 → 4.14.1.
- download-maven-plugin 1.9.0 → 1.13.0.
- GitHub Actions in `ci.yml`:
  - `actions/checkout` v4 → v7
  - `actions/setup-java` v5 → v6
  - `actions/upload-artifact` v4 → v7
  - `actions/download-artifact` v4 → v8
  - `docker/setup-buildx-action` v3 → v4
  - `docker/login-action` v3 → v4
  - `docker/metadata-action` v5 → v6
  - `docker/build-push-action` v6 → v7

### Fixed

- Uploads of up to the documented size limits no longer fail: Spring Framework 7.1 caps the
  disk a multipart part may spill to at 1 MB by default, so `spring.webflux.multipart.max-disk-usage-per-part`
  is now set to 11MB (matching the in-memory codec limit).

- Vote buttons now satisfy the axe `label-content-name-mismatch` rule (WCAG 2.5.3): the `aria-label` ends with the
  visible count, e.g. `Upvote <topic>, 3 upvotes`; `topic-vote.js` keeps it in step on optimistic updates.
- Codec in-memory limit: renamed `spring.codec.max-in-memory-size` (Boot 3 name, silently ignored) to `spring.http.codecs.max-in-memory-size`, so the 11 MB limit now applies instead of the 256 KB default. Added `CodecLimitTest`.
