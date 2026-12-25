import re
from html.parser import HTMLParser
from typing import Any


# 提示后面跟着验证码的词；边界按 ASCII 判断，使紧邻中文的 code、OTP 也能识别。
KEYWORD = re.compile(
    "验证码|校验码|动态码|确认码|认证码|激活码|安全码|动态密码|一次性密码"
    "|驗證碼|確認碼|認證碼|認証コード|確認コード|인증\\s?코드|인증번호"
    "|(?<![A-Za-z0-9_])(?:one[- ]time (?:pass)?(?:code|word)|passcode|OTP|code)(?![A-Za-z0-9_])",
    re.IGNORECASE,
)

# “code”前面是这些词时指邮编、优惠码等，不是验证码。
OTHER_CODE = re.compile(
    "(?<![A-Za-z0-9_])(?:zip|postal|post|area|country|promo|discount|coupon|gift|voucher|referral|invite"
    "|status|error|source|qr|bar|product|order)[ -]?$",
    re.IGNORECASE,
)

# 数字码（可带一个分隔符或逐位分开），或同时含数字和大写字母的短码。
CANDIDATE = re.compile(
    r"(?<![\w.@#/:¥$€£+-])"
    r"(?:[0-9]{4}[ -][0-9]{4}|[0-9]{4,8}|[0-9]{3}[ -][0-9]{3}|[0-9](?: [0-9]){3,7}|[A-Z]-[0-9]{5,8}"
    r"|(?=[A-Z0-9]*[0-9])(?=[A-Z0-9]*[A-Z])[A-Z0-9]{5,8}|[A-Z0-9]{3,4}-[A-Z0-9]{3,4})"
    r"(?![\w@/:%]|[.,-][0-9]|\s?(?:元|年|月|日|号|分钟|小时|px|USD|CNY))"
)

BLANK = re.compile("[\\s\u200b\u200c\u200d\ufeff]+")
YEAR = re.compile("(?:19|20)[0-9]{2}")

# 关键词之后、之前允许的最大距离。
AFTER = 90
BEFORE = 40
# 只检查开头部分，避免超长邮件拖慢处理。
MAX_LENGTH = 20_000
MAX_SOURCE_LENGTH = 400_000


def _normalize(candidate: str) -> str | None:
    """去掉数字码中的分隔符；不含数字的词组（如 SIGN-UP）返回 None。"""

    digits = re.sub("[ -]", "", candidate)
    code = digits if digits.isdigit() else candidate
    return code if re.search("[0-9]", code) else None


def find_verification_code(text: str) -> str | None:
    """从文字中找出验证码；没有明确提示词时返回 None，避免把订单号、年份当成验证码。"""

    content = BLANK.sub(" ", text[:MAX_SOURCE_LENGTH])[:MAX_LENGTH]
    candidates = [
        (code, match.start(), match.end())
        for match in CANDIDATE.finditer(content)
        if (code := _normalize(match.group()))
    ]
    if not candidates:
        return None
    best: str | None = None
    best_distance = float("inf")
    for keyword in KEYWORD.finditer(content):
        if keyword.group().lower() == "code" and OTHER_CODE.search(content[max(0, keyword.start() - 12):keyword.start()]):
            continue
        for code, start, end in candidates:
            after = start - keyword.end()
            before = keyword.start() - end
            # 验证码通常写在提示词之后，前面的数字需要更近才采用。
            if 0 <= after <= AFTER:
                distance = after
            elif 0 <= before <= BEFORE:
                distance = before * 2 + 20
            else:
                continue
            # 版权年份等四位数字只有紧跟提示词时才算。
            if YEAR.fullmatch(code) and distance > 4:
                continue
            if distance < best_distance:
                best, best_distance = code, distance
    return best


class _VisibleText(HTMLParser):
    """收集 HTML 中的可见文字。"""

    HIDDEN = {"style", "script", "title", "template"}

    def __init__(self) -> None:
        super().__init__()
        self.parts: list[str] = []
        self.hidden_tag: str | None = None

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if self.hidden_tag is None and tag in self.HIDDEN:
            self.hidden_tag = tag

    def handle_endtag(self, tag: str) -> None:
        if tag == self.hidden_tag:
            self.hidden_tag = None

    def handle_data(self, data: str) -> None:
        if self.hidden_tag is None:
            self.parts.append(data)


def html_to_text(html: str) -> str:
    """取出邮件 HTML 的可见文字。"""

    parser = _VisibleText()
    parser.feed(html[:MAX_SOURCE_LENGTH])
    parser.close()
    return " ".join(parser.parts)


def mail_verification_code(mail: dict[str, Any]) -> str | None:
    """识别邮件中的验证码，优先使用纯文本正文。"""

    subject = str(mail.get("subject") or "")
    code = find_verification_code(f"{subject}\n{mail.get('text') or ''}")
    if code or not mail.get("html"):
        return code
    return find_verification_code(f"{subject}\n{html_to_text(str(mail['html']))}")
