/* 只负责系统通知，不缓存页面，避免更新后仍显示旧版本。 */

self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (event) => event.waitUntil(self.clients.claim()));

self.addEventListener("push", (event) => {
    let message = {};
    try {
        message = event.data ? event.data.json() : {};
    } catch {
        // 内容无法解析时仍需显示通知，否则浏览器会显示“网站已在后台更新”。
    }
    const {title = "收到新邮件", body = "", mailId = null, code = null, noticeId = null} = message;
    event.waitUntil(self.registration.showNotification(title, {
        body,
        icon: "/icons/icon-192.png?v=4",
        badge: "/icons/badge.png?v=4",
        // 同一封邮件或同一条通知重复送达时只保留一条。
        tag: mailId ? `mail-${mailId}` : noticeId ? `notice-${noticeId}` : "clawemail",
        data: {mailId},
        actions: mailId && code ? [{action: "copy", title: "复制验证码"}] : []
    }));
});

self.addEventListener("notificationclick", (event) => {
    event.notification.close();
    const mailId = event.notification.data?.mailId ?? null;
    const copy = event.action === "copy";
    event.waitUntil((async () => {
        const [client] = await self.clients.matchAll({type: "window", includeUncontrolled: true});
        if (client) {
            await client.focus();
            if (mailId) client.postMessage({type: "open-mail", mailId, copy});
            return;
        }
        await self.clients.openWindow(mailId ? `/?mail=${mailId}${copy ? "&copy=1" : ""}` : "/");
    })());
});
