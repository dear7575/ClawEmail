import type { MetadataRoute } from "next";

/** 让浏览器可以把 Norhaven 安装到桌面，以独立窗口打开。 */
export default function manifest(): MetadataRoute.Manifest {
  return {
    id: "/",
    name: "Norhaven",
    short_name: "Norhaven",
    description: "邮箱管理与新邮件提醒",
    lang: "zh-CN",
    start_url: "/",
    scope: "/",
    display: "standalone",
    background_color: "#0a1522",
    theme_color: "#121317",
    icons: [
      { src: "/icons/icon-192.png?v=5", sizes: "192x192", type: "image/png" },
      { src: "/icons/icon-512.png?v=5", sizes: "512x512", type: "image/png" },
      { src: "/icons/icon-maskable-512.png?v=5", sizes: "512x512", type: "image/png", purpose: "maskable" }
    ]
  };
}
