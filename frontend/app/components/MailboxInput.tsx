import {useId, useMemo} from "react";
import type {Mailbox} from "../api";

const MAX_SUGGESTIONS = 50;

type MailboxInputProps = {
    value: string;
    onChange: (value: string) => void;
    mailboxes: Mailbox[];
    placeholder: string;
    disabled?: boolean;
};

/** 可搜索的邮箱输入框；只提供少量匹配建议，避免邮箱很多时一次渲染全部选项。 */
export function MailboxInput({value, onChange, mailboxes, placeholder, disabled}: MailboxInputProps) {
    const listId = useId();
    const suggestions = useMemo(() => {
        const keyword = value.trim().toLowerCase();
        const matches: Mailbox[] = [];
        for (const mailbox of mailboxes) {
            if (mailbox.email.toLowerCase().includes(keyword)) matches.push(mailbox);
            if (matches.length >= MAX_SUGGESTIONS) break;
        }
        return matches;
    }, [mailboxes, value]);

    return (
        <>
            <input
                type="email"
                list={listId}
                value={value}
                onChange={(event) => onChange(event.target.value.trim())}
                placeholder={placeholder}
                aria-label="目标邮箱"
                autoComplete="off"
                spellCheck={false}
                disabled={disabled}
            />
            <datalist id={listId}>
                {suggestions.map((mailbox) => <option key={mailbox.id} value={mailbox.email}/>)}
            </datalist>
        </>
    );
}
