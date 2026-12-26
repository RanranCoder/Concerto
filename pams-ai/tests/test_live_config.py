import pytest
from live_acceptance import live_config


def test_missing_config_cannot_use_stub(tmp_path):
    path = tmp_path / ".env"
    path.write_text("PAMS_AGENT_API_KEY=dummy\n", encoding="utf-8")
    with pytest.raises(ValueError, match="MODEL") as failure:
        live_config(path)
    assert "dummy" not in str(failure.value)


def test_only_model_configuration_is_loaded(tmp_path):
    path = tmp_path / ".env"
    settings = """PAMS_AGENT_API_KEY="dummy=="
PAMS_AGENT_MODEL=sample
PAMS_AGENT_PROTOCOL=openai_responses
PAMS_AGENT_BASE_URL=https://provider.example/v1
PAMS_PG_PASSWORD=unused
"""
    path.write_text(settings, encoding="utf-8-sig")
    config = live_config(path)
    assert config["apiKey"] == "dummy==" and "unused" not in config.values()
    path.write_text(settings.replace("https:", "http:"), encoding="utf-8")
    with pytest.raises(ValueError, match="HTTPS"):
        live_config(path)
