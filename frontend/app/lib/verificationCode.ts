/** 提示后面跟着验证码的词；“code”单独出现时需排除邮编、优惠码等含义。 */
const KEYWORD = new RegExp([
    "验证码|校验码|动态码|确认码|认证码|激活码|安全码|动态密码|一次性密码",
    "驗證碼|確認碼|認證碼|認証コード|確認コード|인증\\s?코드|인증번호",
    "\\b(?:one[- ]time (?:pass)?(?:code|word)|passcode|OTP)\\b",
    "(?<!\\b(?:zip|postal|post|area|country|promo|discount|coupon|gift|voucher|referral|invite|status|error|source|qr|bar|product|order)[ -]?)\\bcode\\b"
].join("|"), "giu");

/** 数字码（可带一个分隔符或逐位分开），或同时含数字和大写字母的短码。 */
const CANDIDATE = /(?<![\p{L}\p{N}_.@#/:¥$€£+-])(?:\d{4}[ -]\d{4}|\d{4,8}|\d{3}[ -]\d{3}|\d(?: \d){3,7}|[A-Z]-\d{5,8}|(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{5,8}|[A-Z0-9]{3,4}-[A-Z0-9]{3,4})(?![\p{L}\p{N}_@/:%]|[.,-]\d|\s?(?:元|年|月|日|号|分钟|小时|px|USD|CNY))/gu;

/** 关键词之后、之前允许的最大距离。 */
const AFTER = 90;
const BEFORE = 40;
/** 只检查开头部分，避免超长邮件拖慢页面。 */
const MAX_LENGTH = 20_000;

function normalize(candidate: string): string | null {
    const digits = candidate.replace(/[ -]/g, "");
    const code = /^\d+$/.test(digits) ? digits : candidate;
    // 排除不含数字的词组，如 SIGN-UP。
    return /\d/.test(code) ? code : null;
}

/** 从邮件文字中找出验证码；没有明确提示词时返回 null，避免把订单号、年份当成验证码。 */
export function findVerificationCode(text: string): string | null {
    const content = text.replace(/[\s\u200b\u200c\u200d\ufeff]+/g, " ").slice(0, MAX_LENGTH);
    const candidates = Array.from(content.matchAll(CANDIDATE), (match) => ({
        code: normalize(match[0]),
        start: match.index,
        end: match.index + match[0].length
    }));
    let best: { code: string; distance: number } | null = null;
    for (const keyword of content.matchAll(KEYWORD)) {
        const keywordEnd = keyword.index + keyword[0].length;
        for (const {code, start, end} of candidates) {
            if (!code) continue;
            const after = start - keywordEnd;
            const before = keyword.index - end;
            // 验证码通常写在提示词之后，前面的数字需要更近才采用。
            let distance = after >= 0 && after <= AFTER ? after
                : before >= 0 && before <= BEFORE ? before * 2 + 20
                    : Infinity;
            // 版权年份等四位数字只有紧跟提示词时才算。
            if (/^(?:19|20)\d{2}$/.test(code) && distance > 4) distance = Infinity;
            if (distance < (best?.distance ?? Infinity)) best = {code, distance};
        }
    }
    return best?.code ?? null;
}

/** 取出邮件 HTML 的可见文字；DOMParser 不会执行脚本，也不会加载图片。 */
function htmlToText(html: string): string {
    const body = new DOMParser().parseFromString(html, "text/html").body;
    body.querySelectorAll("style, script, title, template").forEach((node) => node.remove());
    const walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT);
    const parts: string[] = [];
    while (walker.nextNode()) parts.push(walker.currentNode.nodeValue ?? "");
    return parts.join(" ");
}

export function mailVerificationCode(mail: {
    subject: string | null;
    text: string | null;
    html: string | null;
}): string | null {
    const subject = mail.subject ?? "";
    return findVerificationCode(`${subject}\n${mail.text ?? ""}`)
        ?? (mail.html ? findVerificationCode(`${subject}\n${htmlToText(mail.html)}`) : null);
}
