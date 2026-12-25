import pytest
from sqlalchemy import text

from app.core.config import get_settings
from app.core.credentials import CredentialKeyError, encrypt_credential
from app.db.claw_repository import ClawRepository
from app.db.credential_migration import prepare_stored_credentials
from app.db.duck_repository import DuckRepository
from app.db.settings_repository import SettingsRepository, create_settings_engine


KEY = "unit-test-encryption-key"
SECRETS = ("api-secret", "cookie-secret", "duck-secret-token", "openai-secret", "bot-secret")


@pytest.fixture
def set_key(monkeypatch):
    def apply(value: str) -> None:
        monkeypatch.setenv("CREDENTIAL_ENCRYPTION_KEY", value)
        get_settings.cache_clear()

    yield apply
    monkeypatch.undo()
    get_settings.cache_clear()


def build(tmp_path):
    engine = create_settings_engine(f"sqlite:///{tmp_path / 'secrets.db'}")
    settings = SettingsRepository(engine)
    return engine, settings, ClawRepository(engine, settings), DuckRepository(engine)


def seed(settings, claw, duck) -> int:
    settings.set("telegram.botToken", "bot-secret")
    settings.set("telegram.chatId", "12345")
    claw.upsert_connection({"id": "conn", "api_key": "api-secret", "dashboard_cookie": "cookie-secret"})
    duck.create_account("duck", "Duck", "duck-secret-token")
    address = duck.save_address({
        "account_id": "duck",
        "address": "a@duck.com",
        "local_part": "a",
        "forwarding_mailbox_email": None,
        "note": None,
        "raw_json": "{}",
    })
    duck.update_openai_password(address["id"], "openai-secret")
    return address["id"]


def assert_readable(settings, claw, duck, address_id) -> None:
    assert settings.get("telegram.botToken") == "bot-secret"
    assert settings.get("telegram.chatId") == "12345"
    assert claw.get_connection("conn")["api_key"] == "api-secret"
    assert claw.list_connections()[0]["dashboard_cookie"] == "cookie-secret"
    assert duck.get_account("duck")["token"] == "duck-secret-token"
    assert duck.get_address(address_id)["openai_password"] == "openai-secret"


def database_bytes(engine, tmp_path) -> bytes:
    engine.dispose()
    return (tmp_path / "secrets.db").read_bytes()


def test_without_key_storage_stays_plaintext(tmp_path, set_key) -> None:
    set_key("")
    engine, *repositories = build(tmp_path)
    address_id = seed(*repositories)

    assert prepare_stored_credentials(engine) == 0
    assert_readable(*repositories, address_id)
    with engine.connect() as connection:
        assert connection.execute(text("SELECT api_key FROM connections")).scalar() == "api-secret"


def test_existing_plaintext_is_migrated_once_and_removed_from_file(tmp_path, set_key) -> None:
    set_key("")
    engine, *repositories = build(tmp_path)
    address_id = seed(*repositories)
    set_key(KEY)

    assert prepare_stored_credentials(engine) == 5
    assert prepare_stored_credentials(engine) == 0
    assert_readable(*repositories, address_id)
    content = database_bytes(engine, tmp_path)
    assert not [secret for secret in SECRETS if secret.encode() in content]


def test_new_credentials_are_written_encrypted(tmp_path, set_key) -> None:
    set_key(KEY)
    engine, *repositories = build(tmp_path)
    address_id = seed(*repositories)

    assert_readable(*repositories, address_id)
    content = database_bytes(engine, tmp_path)
    assert not [secret for secret in SECRETS if secret.encode() in content]


@pytest.mark.parametrize("wrong_key", ["", "another-encryption-key"])
def test_missing_or_wrong_key_is_reported_at_startup(tmp_path, set_key, wrong_key) -> None:
    set_key(KEY)
    engine, *repositories = build(tmp_path)
    seed(*repositories)
    set_key(wrong_key)

    with pytest.raises(CredentialKeyError, match="CREDENTIAL_ENCRYPTION_KEY"):
        prepare_stored_credentials(engine)


def test_short_key_is_rejected(set_key) -> None:
    set_key("short")

    with pytest.raises(CredentialKeyError, match="16"):
        encrypt_credential("secret")
