import {useEffect, useRef} from "react";
import {usePrefs} from "../i18n";

const LINE_COUNT = 64;
const FRAME_MS = 33;
const DARK_STOPS: Array<[number, string]> = [[0, "#aeb4c400"], [0.35, "#9aa1b2"], [0.68, "#efb592"], [1, "#fff1e6"]];
const LIGHT_STOPS: Array<[number, string]> = [[0, "#8f8b8400"], [0.35, "#8f8b84"], [0.68, "#b05a31"], [1, "#d9a98a"]];

type WaveCanvasProps = {
    /** 光线中心和起伏幅度，均为画布高度的比例。 */
    center: number;
    amplitude: number;
};

/** 缓慢流动的光线背景；系统开启“减少动态效果”时只画一帧静态画面。 */
export function WaveCanvas({center, amplitude}: WaveCanvasProps) {
    const {theme} = usePrefs();
    const canvasRef = useRef<HTMLCanvasElement>(null);

    useEffect(() => {
        const canvas = canvasRef.current;
        const context = canvas?.getContext("2d");
        if (!canvas || !context) return;
        const light = theme === "light";
        const still = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
        let width = 0;
        let height = 0;
        let stroke: CanvasGradient | string = "";
        let visible = true;
        let frame = 0;
        let last = 0;

        function draw(seconds: number) {
            if (!context || !width || !height) return;
            context.clearRect(0, 0, width, height);
            context.strokeStyle = stroke;
            for (let index = 0; index < LINE_COUNT; index++) {
                const k = index / LINE_COUNT;
                context.globalAlpha = (light ? 0.34 : 0.42) * Math.sin(k * Math.PI) ** 1.5 + 0.03;
                context.beginPath();
                for (let x = 0; x <= width + 8; x += 8) {
                    const u = x / width;
                    const envelope = 0.25 + 0.75 * Math.sin(Math.min(1, u * 1.02) * Math.PI * 0.82);
                    const wave = Math.sin(u * 4.1 + seconds * 0.16 + k * 1.5) * 0.62
                        + Math.sin(u * 7.3 - seconds * 0.11 + k * 2.7) * 0.3 * k;
                    context.lineTo(
                        x,
                        height * (center + amplitude * envelope * wave + (k - 0.5) * 0.2 * (1 - u * 0.55))
                    );
                }
                context.stroke();
            }
        }

        function resize() {
            if (!canvas || !context) return;
            const ratio = Math.min(window.devicePixelRatio || 1, 2);
            width = canvas.clientWidth;
            height = canvas.clientHeight;
            canvas.width = Math.round(width * ratio);
            canvas.height = Math.round(height * ratio);
            context.setTransform(ratio, 0, 0, ratio, 0, 0);
            const gradient = context.createLinearGradient(0, 0, width, 0);
            for (const [offset, color] of light ? LIGHT_STOPS : DARK_STOPS) gradient.addColorStop(offset, color);
            stroke = gradient;
            draw(still ? 8 : last / 1000);
        }

        function tick(now: number) {
            if (visible && now - last > FRAME_MS) {
                last = now;
                draw(now / 1000);
            }
            frame = requestAnimationFrame(tick);
        }

        const sizeObserver = new ResizeObserver(resize);
        sizeObserver.observe(canvas);
        const visibilityObserver = new IntersectionObserver(([entry]) => {
            visible = entry.isIntersecting;
        });
        visibilityObserver.observe(canvas);
        if (!still) frame = requestAnimationFrame(tick);
        return () => {
            cancelAnimationFrame(frame);
            sizeObserver.disconnect();
            visibilityObserver.disconnect();
        };
    }, [theme, center, amplitude]);

    return <canvas ref={canvasRef} className="wave" aria-hidden="true"/>;
}
