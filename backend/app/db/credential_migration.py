import logging

from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.core.credentials import decrypt_credential, encrypt_credential, encryption_enabled, is_encrypted
from app.db.settings_repository import SENSITIVE_SETTING_KEYS


logger = logging.getLogger(__name__)
CREDENTIAL_COLUMNS = [
    ("connections", "api_key"),
    ("connections", "dashboard_cookie"),
    ("duck_accounts", "token"),
    ("duck_addresses", "openai_password"),
    ("hub_services", "secret"),
    ("notice_sources", "token"),
]


def prepare_stored_credentials(engine: Engine) -> int:
    """启动时校验密钥，并在启用加密后把历史明文凭据转换为密文。

    返回:
        本次加密的凭据数量。

    异常:
        CredentialKeyError: 已有密文，但密钥缺失或不匹配。
    """

    enabled = encryption_enabled()
    converted = 0
    with engine.begin() as connection:
        # 覆盖被替换的明文，避免残留在数据库空闲页中。
        connection.execute(text("PRAGMA secure_delete = ON"))
        tables = set(connection.execute(text("SELECT name FROM sqlite_master WHERE type = 'table'")).scalars())
        for table, column in CREDENTIAL_COLUMNS:
            if table not in tables:
                continue
            rows = connection.execute(text(
                f"SELECT rowid AS row_id, {column} AS value FROM {table} WHERE {column} IS NOT NULL AND {column} != ''"
            )).mappings().all()
            for row in rows:
                if is_encrypted(row["value"]):
                    decrypt_credential(row["value"])
                elif enabled:
                    connection.execute(
                        text(f"UPDATE {table} SET {column} = :value WHERE rowid = :row_id"),
                        {"value": encrypt_credential(row["value"]), "row_id": row["row_id"]},
                    )
                    converted += 1
        for key in sorted(SENSITIVE_SETTING_KEYS):
            value = connection.execute(
                text("SELECT value FROM app_settings WHERE key = :key"), {"key": key}
            ).scalar()
            if is_encrypted(value):
                decrypt_credential(value)
            elif value and enabled:
                connection.execute(
                    text("UPDATE app_settings SET value = :value WHERE key = :key"),
                    {"value": encrypt_credential(value), "key": key},
                )
                converted += 1
    if converted:
        logger.info("已加密历史明文凭据：count=%s", converted)
    return converted
