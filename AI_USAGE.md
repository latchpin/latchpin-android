# How AI is used in Latchpin

Latchpin is a human-led project developed with substantial AI assistance. The human maintainer is responsible for the product design, privacy requirements, engineering decisions and releases.

## Development and review

- **OpenAI Codex (GPT-6)** helps turn requirements into code. It writes and revises implementation code, tests, build configuration, documentation and release notes. It also runs automated checks, investigates failures and helps interpret device logs.
- **Anthropic Claude Opus 5.5** helps with feature planning and visual design materials. It also reviews source snapshots and test evidence, identifies potential security and reliability issues, and proposes fixes and regression tests.

These tools can make mistakes. AI review does not constitute an independent security audit.

## Human validation

The maintainer directs the design and conducts extensive hands-on user acceptance testing (UAT) and validation. This includes testing on a physical Pixel 7 running GrapheneOS, checking sensor and notification behavior, verifying encrypted alert delivery and running overnight monitoring sessions. Field observations inform fixes and release decisions.

Automated tests and emulator runs supplement this work. They cannot establish how every device will behave. The maintainer decides which changes to accept, which limitations to disclose and when a build is ready for release.

The AI tools described here are used during development. Latchpin does not send sensor readings, recordings or event history to these models for analysis.
