"""Renewlet 自带的分类、付款方式和货币。用户没有改过时它的接口返回空列表，由网页补上，这里也一样。"""

from typing import Any


_CATEGORIES = """
productivity|生产力|Productivity|200 80% 50%
entertainment|娱乐|Entertainment|280 70% 55%
lifestyle|生活|Lifestyle|35 90% 55%
finance|理财|Finance|160 84% 45%
streaming|影音流媒体|Streaming|355 78% 58%
music|音乐|Music|320 70% 55%
gaming|游戏|Gaming|250 80% 60%
utilities|公用事业|Utilities|210 18% 48%
cloud_storage|云存储|Cloud Storage|205 85% 54%
education|教育|Education|45 90% 52%
health_fitness|健康健身|Health & Fitness|145 70% 45%
food_dining|餐饮|Food & Dining|18 85% 56%
shopping|购物|Shopping|330 72% 56%
travel|旅行出行|Travel|190 76% 45%
business|商务|Business|225 58% 52%
communication|通讯与邮件|Communication|175 68% 42%
developer_tools|开发工具|Developer Tools|265 68% 58%
design|设计创意|Design|12 78% 60%
ai_tools|AI 工具|AI Tools|275 76% 62%
security_vpn|安全与 VPN|Security & VPN|350 75% 55%
hosting_domains|域名与托管|Hosting & Domains|32 86% 50%
news_media|新闻媒体|News & Media|215 72% 55%
other|其他|Other|220 12% 55%
"""
_PAYMENTS = """
alipay|支付宝|Alipay
wechat|微信支付|WeChat Pay
credit_card|信用卡|Credit Card
debit_card|借记卡|Debit Card
paypal|PayPal|PayPal
apple_pay|Apple Pay|Apple Pay
google_pay|Google Pay|Google Pay
bank_transfer|银行转账|Bank Transfer
crypto|加密货币|Crypto
direct_debit|直接扣款|Direct Debit
money|现金|Cash
samsung_pay|Samsung Pay|Samsung Pay
klarna|Klarna|Klarna
amazon_pay|Amazon Pay|Amazon Pay
sepa|SEPA|SEPA
skrill|Skrill|Skrill
sofort|Sofort|Sofort
stripe|Stripe|Stripe
affirm|Affirm|Affirm
elo|Elo|Elo
facebook_pay|Meta Pay|Meta Pay
giropay|GiroPay|GiroPay
ideal|iDEAL|iDEAL
union_pay|银联|UnionPay
interac|Interac|Interac
paysafe|Paysafe|Paysafe
poli|POLi|POLi
qiwi|QIWI|QIWI
shop_pay|Shop Pay|Shop Pay
venmo|Venmo|Venmo
verifone|Verifone|Verifone
webmoney|WebMoney|WebMoney
other|其他|Other
"""
# 常用的排在前面。
CURRENCIES = """
CNY USD EUR GBP JPY HKD TWD KRW SGD
AED AFN ALL AMD AOA ARS AUD AWG AZN BAM BBD BDT BHD BIF BND BOB BRL BSD BWP BYN BZD CAD CDF CHF CLP COP CRC CUP CVE CZK DJF DKK DOP
DZD EGP ERN ETB FJD GEL GHS GIP GMD GNF GTQ GYD HNL HTG HUF IDR ILS INR IQD IRR ISK JMD JOD KES KGS KHR KMF KWD KZT LAK LBP LKR LRD
LSL LYD MAD MDL MGA MKD MMK MNT MOP MRU MUR MVR MWK MXN MYR MZN NAD NGN NIO NOK NPR NZD OMR PAB PEN PGK PHP PKR PLN PYG QAR RON RSD
RUB RWF SAR SBD SCR SDG SEK SOS SRD SSP STN SVC SYP SZL THB TJS TMT TND TOP TRY TTD TZS UAH UGX UYU UZS VES VND VUV WST XAF XCD XCG
XOF XPF YER ZAR ZMW
""".split()
# 新增的分类依次使用这些颜色。
COLORS = ["200 80% 50%", "350 75% 55%", "160 84% 45%", "35 90% 55%", "280 70% 55%", "180 60% 45%", "45 90% 50%", "320 70% 55%"]
_FIRST_CATEGORIES = {"productivity", "entertainment", "lifestyle", "finance"}


def _item(value: str, zh: str, en: str, color: str = "") -> dict[str, Any]:
    shown = {"id": value, "value": value, "labels": {"zh-CN": zh, "en-US": en}}
    return {**shown, "color": f"hsl({color})"} if color else shown


def _table(text: str) -> list[dict[str, Any]]:
    return [_item(*line.split("|")) for line in text.strip().splitlines()]


CATEGORIES = _table(_CATEGORIES)
PAYMENTS = _table(_PAYMENTS)
BUILT_IN_PAYMENTS = {item["value"] for item in PAYMENTS}


def _missing(items: list[dict[str, Any]], defaults: list[dict[str, Any]]) -> list[dict[str, Any]]:
    seen = {item.get("value") for item in items}
    return [item for item in defaults if item["value"] not in seen]


def complete(config: dict[str, Any]) -> dict[str, Any]:
    """补上自带的内容，规则与网页相同。"""

    categories, payments = config.get("categories") or [], config.get("paymentMethods") or []
    currencies = [item for item in config.get("currencies") or [] if item.get("value") in CURRENCIES]
    if not categories or {item.get("value") for item in categories} == _FIRST_CATEGORIES:
        # 旧版只有四个分类，没有改过时补齐。
        categories = categories + _missing(categories, CATEGORIES)
    everything = [{**_item(code, code, code), "enabled": True} for code in CURRENCIES]
    return {
        **config,
        "categories": categories,
        "statuses": config.get("statuses") or [],
        "paymentMethods": payments + _missing(payments, PAYMENTS),
        "currencies": currencies + _missing(currencies, everything),
    }
