import {useId} from "react";

/** 北港不夏标志：两笔合成“北”字，中间的圆点是港口的灯。与 App 的“北字港”图标一致，配色跟随深浅主题。 */
export function BrandMark({size = 32}: { size?: number }) {
    const id = useId();
    // 小尺寸时放大图案，保证能看清。
    const scale = size <= 40 ? 1.15 : 1.05;
    return (
        <svg className="brand-mark" width={size} height={size} viewBox="0 0 512 512" aria-hidden="true">
            <defs>
                <linearGradient id={`${id}-tile`} x1=".2" y1="0" x2=".6" y2="1">
                    <stop offset="0" className="mark-tile-a"/>
                    <stop offset="1" className="mark-tile-b"/>
                </linearGradient>
                <linearGradient id={`${id}-line`} gradientUnits="userSpaceOnUse" x1="256" y1="110" x2="256" y2="410">
                    <stop offset="0" className="mark-line-a"/>
                    <stop offset="1" className="mark-line-b"/>
                </linearGradient>
                <linearGradient id={`${id}-lamp`} gradientUnits="userSpaceOnUse" x1="150" y1="110" x2="360" y2="390">
                    <stop offset="0" className="mark-lamp-a"/>
                    <stop offset="1" className="mark-lamp-b"/>
                </linearGradient>
            </defs>
            <rect width="512" height="512" fill={`url(#${id}-tile)`}/>
            <g transform={`translate(256 256) scale(${scale}) translate(-256 -262)`}>
                <path
                    d="M196 116V296Q196 366 112 384M112 212H196M316 116V326Q316 384 366 384H400V342M400 168L316 220"
                    fill="none"
                    stroke={`url(#${id}-line)`}
                    strokeWidth="48"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                />
                <circle cx="256" cy="378" r="33" fill={`url(#${id}-lamp)`}/>
            </g>
        </svg>
    );
}
