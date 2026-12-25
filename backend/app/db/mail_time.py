from datetime import datetime, timedelta, timezone
from email.utils import parsedate_to_datetime
from typing import Any


# Claw 返回的无时区时间是北京时间。
CLAW_TIMEZONE = timezone(timedelta(hours=8))
SQLITE_TIME_FORMAT = "%Y-%m-%d %H:%M:%S"


def utc_sort_time(value: Any, now: datetime | None = None) -> str | None:
    """将各来源的收件时间换算为可直接排序的 UTC 文本，无法解析时返回 None。"""

    raw = str(value or "").strip()
    if not raw:
        return None
    try:
        parsed = datetime.fromisoformat(raw)
    except ValueError:
        try:
            parsed = parsedate_to_datetime(raw)
        except ValueError:
            return None
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=CLAW_TIMEZONE)
    try:
        parsed = parsed.astimezone(timezone.utc)
    except OverflowError:
        return None
    # 邮件时间由发件方填写，限制为不晚于当前时间，避免伪造的未来时间长期置顶。
    return min(parsed, now or datetime.now(timezone.utc)).strftime(SQLITE_TIME_FORMAT)
