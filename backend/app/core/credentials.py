import base64

from cryptography.fernet import Fernet, InvalidToken
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

from app.core.config import get_settings


ENCRYPTED_PREFIX = "enc:v1:"
MIN_KEY_LENGTH = 16


class CredentialKeyError(RuntimeError):
    """凭据加密密钥缺失、过短或与已有数据不匹配。"""


def _cipher() -> Fernet | None:
    """按环境配置创建加密器；未配置密钥时返回 None，保持明文兼容。"""

    key = get_settings().credential_encryption_key.strip()
    if not key:
        return None
    if len(key) < MIN_KEY_LENGTH:
        raise CredentialKeyError(f"CREDENTIAL_ENCRYPTION_KEY 至少需要 {MIN_KEY_LENGTH} 个字符，请使用随机值")
    derived = HKDF(algorithm=hashes.SHA256(), length=32, salt=None, info=b"clawemail-credentials-v1").derive(key.encode())
    return Fernet(base64.urlsafe_b64encode(derived))


def encryption_enabled() -> bool:
    """判断是否启用了凭据加密。"""

    return _cipher() is not None


def is_encrypted(value: str | None) -> bool:
    """判断数据库中的值是否为密文。"""

    return bool(value and value.startswith(ENCRYPTED_PREFIX))


def encrypt_credential(value: str | None) -> str | None:
    """加密待入库的凭据；空值、已有密文或未启用加密时原样返回。"""

    if not value or is_encrypted(value):
        return value
    cipher = _cipher()
    return f"{ENCRYPTED_PREFIX}{cipher.encrypt(value.encode()).decode()}" if cipher else value


def decrypt_credential(value: str | None) -> str | None:
    """解密数据库中的凭据；历史明文原样返回。"""

    if not is_encrypted(value):
        return value
    cipher = _cipher()
    if cipher is None:
        raise CredentialKeyError("数据库中的凭据已加密，但未设置 CREDENTIAL_ENCRYPTION_KEY")
    try:
        return cipher.decrypt(value.removeprefix(ENCRYPTED_PREFIX).encode()).decode()
    except InvalidToken as exc:
        raise CredentialKeyError("CREDENTIAL_ENCRYPTION_KEY 与加密数据库凭据时使用的密钥不一致") from exc


def decrypt_fields(row: dict, *fields: str) -> dict:
    """返回指定字段已解密的记录副本。"""

    return {**row, **{field: decrypt_credential(row[field]) for field in fields if field in row}}
