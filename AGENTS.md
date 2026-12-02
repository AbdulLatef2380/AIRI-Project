# AIRI repository execution rules

## End-to-end completion

- When the user asks to finish a task or plan, trace it from the underlying requirement through implementation, integration, failure handling, tests, and documentation. Do not knowingly stop at a partial implementation or leave started work disconnected.
- Before considering a code change complete, run the most relevant tests and available broader gates, inspect the final diff and repository status, and verify that configuration and call sites are wired to the implementation.
- Keep provider, device, deployment, signing, and store evidence fail-closed. Never claim external verification that was not actually performed. If an external prerequisite is unavailable, finish all safe local implementation, document the exact blocker and keep the affected capability disabled.
- Do not report a stage as complete merely because source files or tests were added; distinguish implemented, locally tested, CI/device tested, and externally verified states.

## Repository safety

- Preserve existing uncommitted user changes; inspect before modifying.
- Do not put credentials, provider tokens, private keys, or local machine configuration in source control.
- For authorized repository changes, commit and push only after relevant validation; use a dedicated branch unless the user explicitly requests direct changes to a protected/default branch.
