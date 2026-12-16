from pathlib import Path

from trino_ml import doctor
from trino_ml.settings import Settings


class FakeApi:
    def __init__(self, fail: set[str] | None = None):
        self.fail = fail or set()
        self.calls: list[tuple[str, str | None]] = []

    def repo_info(self, repo_id: str, repo_type: str | None = None):
        self.calls.append((repo_id, repo_type))
        if repo_id in self.fail:
            raise RuntimeError("401 Unauthorized")
        return object()


def _settings(**overrides) -> Settings:
    base = {
        "hf_token": "secret-token",
        "hf_data_repo": "user/trino-data",
        "hf_runs_repo": "user/trino-runs",
        "hf_data_repo_type": "dataset",
        "hf_runs_repo_type": "model",
    }
    base.update(overrides)
    return Settings(**base)


def test_all_checks_pass_with_mocked_api(tmp_path: Path) -> None:
    checks = doctor.run_checks(settings=_settings(), api=FakeApi(), disk_path=tmp_path)
    assert all(check.ok for check in checks)
    names = {check.name for check in checks}
    expected = {"python", "torch", "disco", "hf_token", "hf_data_repo", "hf_runs_repo", "birdset"}
    assert expected <= names


def test_missing_token_fails_token_and_repo_checks() -> None:
    checks = doctor.run_checks(settings=_settings(hf_token=None), api=FakeApi())
    by_name = {check.name: check for check in checks}
    assert not by_name["hf_token"].ok
    assert not by_name["hf_data_repo"].ok
    assert not by_name["hf_runs_repo"].ok
    # El token nunca se imprime
    assert "secret" not in " ".join(check.detail for check in checks)


def test_repo_failure_is_reported() -> None:
    api = FakeApi(fail={"user/trino-data"})
    checks = doctor.run_checks(settings=_settings(), api=api, disk_path=Path("/"))
    by_name = {check.name: check for check in checks}
    assert not by_name["hf_data_repo"].ok
    assert "401" in by_name["hf_data_repo"].detail
    assert by_name["hf_runs_repo"].ok
    assert by_name["birdset"].ok


def test_birdset_failure_is_reported() -> None:
    class FailingBirdset(FakeApi):
        def repo_info(self, repo_id: str, repo_type: str | None = None):
            if repo_id == doctor.BIRDSET_REPO:
                raise RuntimeError("connection refused")
            return super().repo_info(repo_id, repo_type)

    checks = doctor.run_checks(settings=_settings(), api=FailingBirdset(), disk_path=Path("/"))
    by_name = {check.name: check for check in checks}
    assert not by_name["birdset"].ok


def test_print_report_returns_false_on_failure(capsys) -> None:
    checks = [doctor.Check("x", False, "motivo")]
    assert doctor.print_report(checks) is False
    assert "FALLÓ" in capsys.readouterr().out
