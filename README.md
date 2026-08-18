# Harness Engineering Practical Labs (Cloud 2026)

This repository is the working environment for the **Agent Harness Engineering 云端实践实验手册（2026）**.

## Environment

- GitHub Codespaces
- Python 3.12
- pytest
- Standard-library-first implementation

## Start

Open a Codespace on `main`, then run:

```bash
make doctor
make test
```

The initial repository intentionally contains only the environment skeleton and a smoke test. Harness implementation will be added progressively, Lab by Lab.

## Learning workflow

For each Lab:

1. Predict the result first.
2. Run the code.
3. Inject a failure.
4. Observe state / event / trace evidence.
5. Fix the invariant.
6. Add a regression test.
7. Explain the result.
8. Commit a checkpoint.

Do not commit runtime artifacts such as `data/*.db` or `data/*.jsonl`, and never commit API keys.
