.PHONY: doctor test

doctor:
	@python --version
	@python -m pytest --version
	@python -c "from pathlib import Path; assert Path('mini_harness').exists(); print('workspace: OK')"

test:
	@python -m pytest -q
