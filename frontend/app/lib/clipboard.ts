/** 复制文字；通过 http 访问或剪贴板权限被拒时，改用选中后复制的方式。 */
export async function copyText(value: string): Promise<void> {
    try {
        await navigator.clipboard.writeText(value);
        return;
    } catch {
        // 继续使用下面的备用方式。
    }
    const holder = document.createElement("textarea");
    holder.value = value;
    holder.style.position = "fixed";
    holder.style.opacity = "0";
    document.body.appendChild(holder);
    holder.select();
    const copied = document.execCommand("copy");
    holder.remove();
    if (!copied) throw new Error("复制失败，请手动复制");
}
