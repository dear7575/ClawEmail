import {FlatCompat} from "@eslint/eslintrc";

const compat = new FlatCompat({baseDirectory: import.meta.dirname});

const config = [
    {ignores: [".next/**", "node_modules/**", "next-env.d.ts"]},
    ...compat.extends("next/core-web-vitals", "next/typescript"),
    {
        rules: {
            // 接口原始 JSON 的结构由上游决定，仅在解析边界使用 any。
            "@typescript-eslint/no-explicit-any": "warn"
        }
    }
];

export default config;
