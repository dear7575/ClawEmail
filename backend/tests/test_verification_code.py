import time

import pytest

from app.services.verification_code import find_verification_code, mail_verification_code


@pytest.mark.parametrize(("content", "expected"), [
    ("您的验证码是 482913，十分钟内有效", "482913"),
    ("您的登录验证码\n验证码 000000 十分钟内有效。", "000000"),
    ("Your verification code is: 123-456", "123456"),
    ("Your ChatGPT code is 382910", "382910"),
    ("验证码：4 8 2 9 1 3", "482913"),
    ("G-582910 is your Google verification code.", "G-582910"),
    ("Enter this code: AB12CD to continue", "AB12CD"),
    ("登录code：558213", "558213"),
    ("Zip code 94105, thanks", None),
    ("Use promo code SAVE20 today", None),
    ("订单号 20251225 已发货，金额 1299.00", None),
    ("您的验证码已过期 © 2025 示例公司", None),
    ("验证码 2025", "2025"),
    ("【示例】123456（登录验证码），请勿泄露", "123456"),
    ("验证码有效期 10 分钟：\n771204\n订单 88991234", "771204"),
    ("本月账单 2025-12-25 13:42", None),
    ("Your one-time password is 90817263", "90817263"),
    ("お客様の確認コード：558812", "558812"),
    ("安全验证码 2025年12月25日 发送：664411", "664411"),
    ("Your code: XK7-P2Q", "XK7-P2Q"),
    ("Status code 5020 from server", None),
    ("请在 5分钟 内输入验证码。电话 13800138000", None),
    ("验证码 4321。", "4321"),
    ("click to verify your email address", None),
    ("Hi, order #123456: your verification code is 998877.", "998877"),
    ("The code is 1234 5678", "12345678"),
    ("Your verification code\nG-518010", "G-518010"),
    ("您的订单已发货\n订单号 202612270088，运单号 SF1234567890，金额 128.50 元，日期 2026-12-27", None),
    ("Verify your email address\nVerification code 349222 Reference 88412093 Call 400-820-8820 © 2026", "349222"),
])
def test_find_verification_code(content: str, expected: str | None) -> None:
    assert find_verification_code(content) == expected


def test_verification_code_from_html_ignores_hidden_content() -> None:
    mail = {
        "subject": "注册验证码",
        "text": None,
        "html": "<title>code 111111</title><style>.a{color:#222222}</style><p>您的验证码为</p>"
                "<b>7</b> <b>0</b> <b>9</b> <b>1</b> <b>4</b> <b>5</b>",
    }

    assert mail_verification_code(mail) == "709145"


def test_very_long_mail_does_not_block() -> None:
    started_at = time.perf_counter()

    find_verification_code("验证码 " + "A1 " * 200_000)
    find_verification_code("code " * 200_000 + "1" * 100_000)

    assert time.perf_counter() - started_at < 5
