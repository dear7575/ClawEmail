import {useId} from "react";

/** ClawEmail 标志，与浏览器标签页和手机桌面图标使用同一图案。 */
export function BrandMark({size = 32}: { size?: number }) {
    const id = useId();
    return (
        <svg className="brand-mark" width={size} height={size} viewBox="0 0 512 512" aria-hidden="true">
            <defs>
                <linearGradient id={`${id}-tile`} x1="0" y1="0" x2=".6" y2="1">
                    <stop offset="0" stopColor="#2b2e36"/>
                    <stop offset="1" stopColor="#0b0c0f"/>
                </linearGradient>
                <linearGradient id={`${id}-flap`} x1="0" y1="0" x2="1" y2="1">
                    <stop offset="0" stopColor="#f8cdb1"/>
                    <stop offset="1" stopColor="#c9764a"/>
                </linearGradient>
            </defs>
            <rect width="512" height="512" rx="118" fill={`url(#${id}-tile)`}/>
            <path
                d="M96 196v170a44 44 0 0 0 44 44h232a44 44 0 0 0 44-44V196L282 296a44 44 0 0 1-52 0Z"
                fill="#f1f1ef"
            />
            <path
                d="M140 108h232a44 44 0 0 1 42 32L272 252a26 26 0 0 1-32 0L98 140a44 44 0 0 1 42-32Z"
                fill={`url(#${id}-flap)`}
            />
        </svg>
    );
}
