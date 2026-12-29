import {useId} from "react";

/** ClawEmail 标志：C 形收件箱接住一封信，合起来是字母 C 和 E。配色跟随深浅主题。 */
export function BrandMark({size = 32}: { size?: number }) {
    const id = useId();
    // 小尺寸时放大图案，保证能看清。
    const scale = size <= 40 ? 1.1 : 1;
    return (
        <svg className="brand-mark" width={size} height={size} viewBox="0 0 512 512" aria-hidden="true">
            <defs>
                <linearGradient id={`${id}-tile`} x1="0" y1="0" x2=".5" y2="1">
                    <stop offset="0" className="mark-tile-a"/>
                    <stop offset="1" className="mark-tile-b"/>
                </linearGradient>
                <linearGradient id={`${id}-box`} x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0" className="mark-box-a"/>
                    <stop offset="1" className="mark-box-b"/>
                </linearGradient>
                <linearGradient id={`${id}-mail`} x1="0" y1="0" x2="1" y2="1">
                    <stop offset="0" className="mark-mail-a"/>
                    <stop offset="1" className="mark-mail-b"/>
                </linearGradient>
            </defs>
            <rect width="512" height="512" rx="118" fill={`url(#${id}-tile)`}/>
            <g transform={`translate(256 256) scale(${scale}) translate(-261 -256)`}>
                <path
                    d="M220 104H372a36 36 0 0 1 0 72H232a52 52 0 0 0-52 52v56a52 52 0 0 0 52 52H372a36 36 0 0 1 0 72H220A116 116 0 0 1 104 292V220A116 116 0 0 1 220 104Z"
                    fill={`url(#${id}-box)`}
                />
                <rect x="222" y="216" width="200" height="80" rx="40" fill={`url(#${id}-mail)`}/>
            </g>
        </svg>
    );
}
