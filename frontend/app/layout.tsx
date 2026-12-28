import type { Metadata, Viewport } from "next";
import { GeistSans } from "geist/font/sans";
import { GeistMono } from "geist/font/mono";
import "./globals.css";

export const metadata: Metadata = {
  title: "ClawEmail",
  description: "ClawEmail migration workspace",
  icons: {
    // 版本参数让浏览器放弃缓存的旧图标。
    // SVG 图标会跟随系统深浅色，不支持的浏览器使用 ico。
    icon: [
      { url: "/favicon.ico?v=3", sizes: "32x32" },
      { url: "/icons/icon.svg?v=3", type: "image/svg+xml" }
    ],
    apple: "/icons/apple-touch-icon.png?v=3"
  }
};

export const viewport: Viewport = {
  themeColor: "#121317"
};

// 在首次绘制前应用已保存的主题，避免浅色用户先看到深色闪烁。
const APPLY_THEME = `try{if(localStorage.getItem("theme")==="light"){document.documentElement.dataset.theme="light";document.documentElement.style.colorScheme="light"}}catch{}`;

// 浏览器可能在页面脚本加载前就允许安装，先保存事件供“安装到桌面”按钮使用。
const KEEP_INSTALL_PROMPT = `addEventListener("beforeinstallprompt",function(e){e.preventDefault();window.clawInstallPrompt=e;dispatchEvent(new Event("clawinstallchange"))});addEventListener("appinstalled",function(){window.clawInstallPrompt=null;dispatchEvent(new Event("clawinstallchange"))})`;

export default function RootLayout({
  children
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="zh-CN" className={`${GeistSans.variable} ${GeistMono.variable}`} suppressHydrationWarning>
      <head>
        <script dangerouslySetInnerHTML={{ __html: APPLY_THEME }} />
        <script dangerouslySetInnerHTML={{ __html: KEEP_INSTALL_PROMPT }} />
      </head>
      <body>{children}</body>
    </html>
  );
}
