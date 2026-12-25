"use client";

import dynamic from "next/dynamic";

// 初始状态依赖浏览器存储（登录、主题、页面），预渲染会造成水合不一致。
const ClientApp = dynamic(
  () => Promise.all([import("./App"), import("./i18n")]).then(([{App}, {PrefsProvider: Provider}]) => (
    function ClientRoot() {
      return <Provider><App /></Provider>;
    }
  )),
  {ssr: false}
);

export default function HomePage() {
  return <ClientApp />;
}
