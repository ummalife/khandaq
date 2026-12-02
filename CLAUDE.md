# Khandaq: instructions for agents

- **Every platform.** A feature, a fix or an improvement is done only when it is in Android, iOS, macOS, Windows and
  Linux, wherever it applies, and was used there by hand. Read [docs/PARITY.md](docs/PARITY.md) before the work, change
  its matrix in the same pull request and run `python3 scripts/check-parity.py`. A platform is left out only for a
  reason in its operating system, and the reason is written down. What was not tested is named.
- **One rule, three ports.** Behaviour shared by the clients starts with a contract and vectors (`docs/`, `design/`,
  `tools/`), as names and links do.
- [CONTRIBUTING.md](CONTRIBUTING.md) has the rest: protocol compatibility, style, secrets, documentation in English.
