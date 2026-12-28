"""Renewlet 的日期推算和花费统计，规则与它的网页一致。"""

import calendar
from collections.abc import Callable, Iterator
from datetime import date, timedelta
from typing import Any


Convert = Callable[[float, str], float | None]
MONTHS = {"monthly": 1, "quarterly": 3, "semi-annual": 6, "annual": 12}
RUNNING = {"active", "trial"}
TREND_MONTHS = 12
# 一个月按 30 天、一周按 4.33 周折算，与 Renewlet 相同。
DAYS_PER_MONTH = 30
WEEKS_PER_MONTH = 4.33


def parse_day(value: Any) -> date | None:
    """读取 2026-12-28 这样的日期。"""

    try:
        return date.fromisoformat(str(value or ""))
    except ValueError:
        return None


def number(value: Any) -> float:
    """读取金额。"""

    try:
        return float(value or 0)
    except (TypeError, ValueError):
        return 0.0


def add_months(day: date, months: int) -> date:
    """往后推几个月，没有这一天时用月底。"""

    index = day.year * 12 + day.month - 1 + months
    year, month = divmod(index, 12)
    return date(year, month + 1, min(day.day, calendar.monthrange(year, month + 1)[1]))


def add_term(day: date, count: int, unit: str) -> date:
    """往后推一段时间，单位为 day、week、month、year。"""

    if unit in {"day", "week"}:
        return day + timedelta(days=count * (7 if unit == "week" else 1))
    return add_months(day, count * (12 if unit == "year" else 1))


def period(item: dict[str, Any]) -> tuple[int, str] | None:
    """一个周期有多长；一次性付款没有周期。"""

    cycle = item.get("billingCycle")
    if cycle == "weekly":
        return 1, "week"
    if cycle in MONTHS:
        return MONTHS[cycle], "month"
    count, unit = item.get("customDays"), item.get("customCycleUnit")
    if cycle == "custom" and isinstance(count, int) and count > 0 and unit in {"day", "week", "month", "year"}:
        return count, unit
    return None


def is_buyout(item: dict[str, Any]) -> bool:
    """一次买断，没有到期时间。"""

    return item.get("billingCycle") == "one-time" and not item.get("oneTimeTermCount")


def status_of(item: dict[str, Any], today: date) -> str:
    """实际状态：过了日期还没有续费的算作已到期。"""

    status, due = str(item.get("status") or ""), parse_day(item.get("nextBillingDate"))
    if status in RUNNING and not is_buyout(item) and due and due < today:
        return "expired"
    return status


def _anchor(item: dict[str, Any]) -> date | None:
    return parse_day(item.get("startDate") if item.get("autoCalculateNextBillingDate") else item.get("nextBillingDate"))


def _cycles(item: dict[str, Any], after: date) -> Iterator[date]:
    """从起点按周期推算 [after] 之后的日期；每次都从起点算，避免月底的日期越推越早。"""

    anchor, length = _anchor(item), period(item)
    if not anchor or not length:
        return
    count, unit = length
    if unit in {"day", "week"}:
        step = count * (7 if unit == "week" else 1)
        index = max(1, (after - anchor).days // step)
    else:
        step = count * (12 if unit == "year" else 1)
        index = max(1, ((after.year - anchor.year) * 12 + after.month - anchor.month) // step)
    try:
        while True:
            day = add_term(anchor, count * index, unit)
            if day > after:
                yield day
            index += 1
    except (ValueError, OverflowError):
        # 超出能表示的年份。
        return


def renew_date(item: dict[str, Any], today: date) -> date | None:
    """点“已续费”后的下次日期；自动续费、一次性付款和已停用的不能手动续费。"""

    due = parse_day(item.get("nextBillingDate"))
    if item.get("autoRenew") or item.get("status") not in {*RUNNING, "expired"} or not due:
        return None
    return next(_cycles(item, max(due, today)), None)


def pay_dates(item: dict[str, Any], start: date, end: date) -> list[date]:
    """一段时间里要付款的日期，两头都包含。"""

    due = parse_day(item.get("nextBillingDate"))
    if item.get("status") not in RUNNING or not due or not period(item):
        return []
    found = [due] if start <= due <= end else []
    for day in _cycles(item, max(due, start - timedelta(days=1))):
        if day > end:
            break
        found.append(day)
    return found


def _term_monthly(amount: float, count: int, unit: str) -> float:
    if unit == "day":
        return amount * DAYS_PER_MONTH / count
    if unit == "week":
        return amount * WEEKS_PER_MONTH / count
    return amount / (count * (12 if unit == "year" else 1))


def monthly(item: dict[str, Any], amount: float) -> float:
    """折算成每月的花费；买断的不算。"""

    length = period(item)
    if not length and item.get("billingCycle") == "one-time" and item.get("oneTimeTermCount"):
        length = (int(item["oneTimeTermCount"]), str(item.get("oneTimeTermUnit") or "month"))
    return _term_monthly(amount, *length) if length else 0.0


def own_share(item: dict[str, Any], exchange: Callable[[float, str, str], float | None]) -> float:
    """和别人分摊后自己要付的部分。"""

    price, sharing = number(item.get("price")), item.get("costSharing") or {}
    members = sharing.get("members") or []
    if not sharing.get("enabled") or not members:
        return price
    if sharing.get("splitMode") != "custom":
        return round(price - round(price - round(price / (len(members) + 1), 2), 2), 2)
    own = str(item.get("currency") or "")
    others = 0.0
    for member in members:
        amount, currency = number(member.get("customAmount")), str(member.get("currency") or own)
        others += round(exchange(amount, currency, own) or amount, 2)
    return round(max(price - others, 0), 2)


def statistics(items: list[dict[str, Any]], today: date, convert: Convert, amount_of: Callable[[dict[str, Any]], float], budget: float) -> dict[str, Any]:
    """花费统计。[amount_of] 决定按全价还是按自己分摊的部分；没有汇率的不计入，数量放在 skipped。"""

    first = today.replace(day=1)
    buckets = [{"month": f"{add_months(first, index):%Y-%m}", "cash": 0.0, "spread": 0.0, "items": {}} for index in range(TREND_MONTHS)]
    end = add_months(first, TREND_MONTHS) - timedelta(days=1)
    by = {"category": {}, "paymentMethod": {}}
    total = saved = 0.0
    count = skipped = 0
    top: dict[str, Any] | None = None
    for item in items:
        amount = convert(amount_of(item), str(item.get("currency") or ""))
        if amount is None:
            skipped += 1
            continue
        per_month, running = monthly(item, amount), status_of(item, today) in RUNNING
        if not is_buyout(item):
            if running:
                total += per_month
                count += 1
                if not top or per_month > top["amount"]:
                    top = {"id": item.get("id"), "name": item.get("name"), "amount": per_month}
                for field, sums in by.items():
                    key = str(item.get(field) or "")
                    sums[key] = sums.get(key, 0.0) + per_month
            else:
                saved += per_month
        for day in pay_dates(item, today, end):
            bucket = buckets[(day.year - first.year) * 12 + day.month - first.month]
            bucket["cash"] += amount
            entry = bucket["items"].setdefault(item.get("id"), {"id": item.get("id"), "name": item.get("name"), "amount": 0.0, "count": 0})
            entry["amount"] += amount
            entry["count"] += 1
        if running and per_month:
            starts, due = parse_day(item.get("startDate")), parse_day(item.get("nextBillingDate"))
            for index, bucket in enumerate(buckets):
                opens = add_months(first, index)
                if item.get("billingCycle") != "one-time" or (starts and due and starts < add_months(opens, 1) and due >= opens):
                    bucket["spread"] += per_month

    def ranked(sums: dict[str, float]) -> list[dict[str, Any]]:
        return [{"value": key, "amount": round(value, 2)} for key, value in sorted(sums.items(), key=lambda pair: -pair[1]) if value > 0]

    return {
        "monthly": round(total, 2), "yearly": round(total * 12, 2), "daily": round(total / DAYS_PER_MONTH, 2), "count": count,
        "average": round(total / count, 2) if count else 0, "saved": round(saved, 2), "budget": budget, "skipped": skipped,
        "top": top and {**top, "amount": round(top["amount"], 2)},
        "categories": ranked(by["category"]), "payments": ranked(by["paymentMethod"]),
        "trend": [
            {**bucket, "cash": round(bucket["cash"], 2), "spread": round(bucket["spread"], 2),
             "items": [{**entry, "amount": round(entry["amount"], 2)} for entry in sorted(bucket["items"].values(), key=lambda entry: -entry["amount"])]}
            for bucket in buckets
        ],
    }
