export type Mailbox = {
  id: string;
  connection_id: string | null;
  provider_mailbox_id: string | null;
  email: string;
  prefix: string;
  display_name: string | null;
  account_id: string | null;
  status: string;
  openclaw_status: string | null;
  install_command: string | null;
  auth_url: string | null;
  comm_level: number | null;
  ext_receive_type: number | null;
  ext_send_type: number | null;
  created_at: string;
  updated_at: string;
};

export type MailSummary = {
  id: number;
  connection_id: string | null;
  provider_mail_id: string;
  mailbox_email: string;
  source: string | null;
  address: string | null;
  subject: string | null;
  text: string | null;
  html: string | null;
  has_attachments: number;
  read_at: string | null;
  received_at: string | null;
  created_at: string;
};

export type MailDetail = MailSummary & {
  parsed: any;
  verification_code: string | null;
  attachments: Array<{
    id: number;
    mail_id: number;
    provider_part_id: string;
    filename: string | null;
    content_type: string | null;
    size: number | null;
  }>;
};

export type ClawAuthStatus = {
  id: string | null;
  connected: boolean;
  hasApiKey: boolean;
  hasDashboardCookie: boolean;
  userEmail: string | null;
  workspaceId: string | null;
  workspaceName: string | null;
  parentMailboxId: string | null;
  rootPrefix: string | null;
  domain: string | null;
  apiKeyPrefix: string | null;
  apiKeySuffix: string | null;
  status: string | null;
  label: string | null;
};

export type ListenerSnapshot = {
  connectionId?: string;
  email: string;
  status: string;
  startedAt?: string | null;
  lastEventAt?: string | null;
  error?: string | null;
};

export type InbucketSettings = {
  baseUrl: string;
  username: string;
  hasPassword: boolean;
};

export type ListenerSettings = {
  logMode: "quiet" | "lifecycle" | "verbose";
  reconnectMode: "standard" | "slow";
  inboxSyncInterval: "manual" | "30" | "60" | "300";
};

export type DuckAccount = {
  id: string;
  label: string;
  status: string;
  last_error: string | null;
  last_used_at: string | null;
  created_at: string;
  updated_at: string;
  token_prefix: string | null;
  token_suffix: string | null;
};

export type DuckAddress = {
  id: number;
  account_id: string;
  address: string;
  local_part: string;
  forwarding_mailbox_email: string | null;
  note: string | null;
  status: string;
  raw_json: string;
  has_openai_password: boolean;
  created_at: string;
  updated_at: string;
};

export type SystemNetworkSettings = {
  proxyUrl: string;
  timeoutMs: number;
};

export type TelegramSettings = {
  enabled: boolean;
  chatId: string;
  hasBotToken: boolean;
  botTokenPreview: string | null;
  messageFormat: "html" | "plain";
  webhookBaseUrl: string;
  commandsInstalled: boolean;
  webhookBaseUrlConfigured: boolean;
};

export type PushDevice = {
  id: string;
  label: string;
  createdAt: string;
  lastSentAt: string | null;
};

export type RuntimeMode = "server" | "unknown";

export type PagedResult<T> = {
  items: T[];
  total: number;
  count: number;
  limit: number;
  offset: number;
};

let runtimeMode: RuntimeMode = "unknown";

function readStoredAdminPassword(): string {
  if (typeof localStorage === "undefined") return "";
  return localStorage.getItem("adminPassword") ?? "";
}

let adminPassword = readStoredAdminPassword();

export function getAdminPassword() {
  return adminPassword;
}

export function setAdminPassword(value: string) {
  adminPassword = value;
  if (value) {
    localStorage.setItem("adminPassword", value);
  } else {
    localStorage.removeItem("adminPassword");
  }
}

async function requestJson<T>(
  path: string,
  init: RequestInit = {},
  adminPasswordOverride = adminPassword
): Promise<T> {
  const headers = new Headers(init.headers);
  headers.set("x-admin-password", adminPasswordOverride);
  if (init.body !== undefined && !headers.has("content-type")) {
    headers.set("content-type", "application/json");
  }

  const response = await fetch(path, {
    ...init,
    headers
  });
  const text = await response.text();
  let data: any = null;
  if (text) {
    try {
      data = JSON.parse(text);
    } catch {
      data = { error: text };
    }
  }
  if (!response.ok) {
    const details = Array.isArray(data?.details)
      ? data.details
        .map((item: any) => {
          const path = Array.isArray(item?.path) ? item.path.join(".") : "";
          return path ? `${path}: ${item?.message ?? "invalid"}` : item?.message ?? "invalid";
        })
        .join("; ")
      : "";
    throw new Error(details ? `${data?.error ?? `HTTP ${response.status}`}: ${details}` : data?.error ?? `HTTP ${response.status}`);
  }
  return data as T;
}

export async function verifyAdminPassword(value: string): Promise<ClawAuthStatus> {
  return requestJson<ClawAuthStatus>("/api/auth/claw/status", {}, value);
}

export async function fetchConnections(): Promise<ClawAuthStatus[]> {
  const data = await requestJson<{ items: ClawAuthStatus[] }>("/api/connections");
  return data.items;
}

function parseResponseBody(text: string): any {
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    return { error: text };
  }
}

export async function sendConnectionLoginCode(email: string): Promise<void> {
  await requestJson<{ success: boolean }>("/api/connections/send-code", {
    method: "POST",
    body: JSON.stringify({ email })
  });
}

export async function verifyConnectionLoginCode(email: string, code: string): Promise<{
  connection: ClawAuthStatus;
  auth: ClawAuthStatus;
  syncedMailboxes: number;
}> {
  return requestJson("/api/connections/verify-code", {
    method: "POST",
    body: JSON.stringify({ email, code })
  });
}

export async function refreshConnection(connectionId: string): Promise<{
  connection: ClawAuthStatus;
  auth: ClawAuthStatus;
  syncedMailboxes: number;
}> {
  return requestJson(`/api/connections/${encodeURIComponent(connectionId)}/refresh`, {
    method: "POST"
  });
}

export async function disconnectConnection(connectionId: string): Promise<ClawAuthStatus> {
  return requestJson(`/api/connections/${encodeURIComponent(connectionId)}/logout`, {
    method: "POST"
  });
}

export async function deleteConnection(connectionId: string): Promise<void> {
  await requestJson<{ success: boolean }>(`/api/connections/${encodeURIComponent(connectionId)}/delete`, {
    method: "POST"
  });
}

export async function fetchMailboxes(sync = false, connectionId?: string): Promise<Mailbox[]> {
  const params = new URLSearchParams();
  if (sync) params.set("sync", "true");
  if (connectionId) params.set("connectionId", connectionId);
  const query = params.toString();
  const data = await requestJson<{ items: Mailbox[] }>(`/api/mailboxes${query ? `?${query}` : ""}`);
  return data.items;
}

export async function createMailbox(suffix: string, connectionId?: string): Promise<Mailbox> {
  return requestJson<Mailbox>("/api/mailboxes", {
    method: "POST",
    body: JSON.stringify({ suffix, connectionId })
  });
}

export async function deleteMailbox(id: string): Promise<void> {
  await requestJson<{ success: boolean }>(`/api/mailboxes/${encodeURIComponent(id)}`, {
    method: "DELETE"
  });
}

export type CommunicationSettingsInput = {
  commLevel: 0 | 1 | 2;
  extReceiveType?: 0 | 1;
  extSendType?: 0 | 1;
};

export async function updateMailboxCommunicationSettings(
  id: string,
  input: CommunicationSettingsInput
): Promise<Mailbox> {
  return requestJson<Mailbox>(`/api/mailboxes/${encodeURIComponent(id)}/comm-settings`, {
    method: "POST",
    body: JSON.stringify(input)
  });
}

export type MailSyncError = {
  connectionId: string | null;
  mailbox: string;
  error: string;
};

export type MailListResult = PagedResult<MailSummary> & {
  syncErrors?: MailSyncError[];
};

export async function fetchMails(
  mailbox?: string,
  limit = 50,
  offset = 0,
  sync = false,
  connectionId?: string,
  keyword?: string,
  unreadOnly = false
): Promise<MailListResult> {
  const params = new URLSearchParams({ limit: String(limit), offset: String(offset) });
  if (mailbox) params.set("mailbox", mailbox);
  if (sync) params.set("sync", "true");
  if (connectionId) params.set("connectionId", connectionId);
  if (keyword) params.set("keyword", keyword);
  if (unreadOnly) params.set("unread", "true");
  return requestJson(`/api/mails?${params.toString()}`);
}

export type MailStats = {
  total: number;
  unread: number;
};

export async function fetchMailStats(): Promise<MailStats> {
  return requestJson<MailStats>("/api/mails/stats");
}

export type DailyMailCount = {
  date: string;
  count: number;
};

/** 按浏览器所在时区读取最近每天的收信数量，最后一项是今天。 */
export async function fetchDailyMailCounts(days = 14): Promise<DailyMailCount[]> {
  const params = new URLSearchParams({ days: String(days), utcOffset: String(-new Date().getTimezoneOffset()) });
  const data = await requestJson<{ items: DailyMailCount[] }>(`/api/mails/daily?${params.toString()}`);
  return data.items;
}

export type MailboxSummary = {
  email: string;
  total: number;
  unread: number;
  latest_subject: string | null;
  latest_at: string | null;
};

/** 读取一页邮箱各自的邮件数和最近主题，最多 100 个。 */
export async function fetchMailboxSummaries(connectionId: string, emails: string[]): Promise<MailboxSummary[]> {
  const params = new URLSearchParams({ connectionId });
  for (const email of emails) params.append("mailbox", email);
  const data = await requestJson<{ items: MailboxSummary[] }>(`/api/mails/mailbox-summary?${params.toString()}`);
  return data.items;
}

export async function fetchMail(id: number): Promise<MailDetail> {
  return requestJson(`/api/mails/${id}`);
}

export async function deleteMail(id: number): Promise<void> {
  await requestJson<{ success: boolean }>(`/api/mails/${id}`, {
    method: "DELETE"
  });
}

export type ClearMailsResult = {
  success: boolean;
  deleted: number;
  failed: number;
  errors: Array<{
    id: number;
    mailboxEmail: string;
    providerMailId: string;
    error: string;
  }>;
};

export async function clearMails(input: {
  mailbox?: string;
  connectionId?: string;
  keyword?: string;
} = {}): Promise<ClearMailsResult> {
  const params = new URLSearchParams();
  if (input.keyword) params.set("keyword", input.keyword);
  if (input.mailbox) params.set("mailbox", input.mailbox);
  if (input.connectionId) params.set("connectionId", input.connectionId);
  const query = params.toString();
  const result = await fetch(`/api/mails${query ? `?${query}` : ""}`, {
    method: "DELETE",
    headers: {
      "x-admin-password": adminPassword
    }
  });
  const text = await result.text();
  const data = parseResponseBody(text);
  if (!result.ok && result.status !== 207) {
    throw new Error(data?.error ?? `HTTP ${result.status}`);
  }
  return data as ClearMailsResult;
}

export type MarkMailsReadResult = {
  success: boolean;
  updated: number;
};

export async function markMailsRead(input: {
  mailbox?: string;
  connectionId?: string;
  keyword?: string;
} = {}): Promise<MarkMailsReadResult> {
  const params = new URLSearchParams();
  if (input.keyword) params.set("keyword", input.keyword);
  if (input.mailbox) params.set("mailbox", input.mailbox);
  if (input.connectionId) params.set("connectionId", input.connectionId);
  const query = params.toString();
  return requestJson<MarkMailsReadResult>(`/api/mails/mark-read${query ? `?${query}` : ""}`, {
    method: "POST"
  });
}

export type SendMailInput = {
  from: string;
  to: string[];
  cc?: string[];
  bcc?: string[];
  subject?: string;
  body?: string;
  html?: boolean;
};

export async function sendMail(input: SendMailInput) {
  return requestJson<{ status: "sent" }>("/api/send", {
    method: "POST",
    body: JSON.stringify(input)
  });
}

export type ReplyMailInput = {
  mailId: number;
  body?: string;
  html?: boolean;
  toAll?: boolean;
};

export async function replyMail(input: ReplyMailInput) {
  return requestJson<{ status: "sent" }>("/api/reply", {
    method: "POST",
    body: JSON.stringify(input)
  });
}

export function createEventSource(): EventSource {
  return new EventSource(`/api/events?token=${encodeURIComponent(adminPassword)}`);
}

export function getRuntimeMode(): RuntimeMode {
  return runtimeMode;
}

export function setRuntimeMode(value: RuntimeMode) {
  runtimeMode = value;
}

export async function fetchClawAuthStatus(): Promise<ClawAuthStatus> {
  return requestJson<ClawAuthStatus>("/api/auth/claw/status");
}

export async function sendClawLoginCode(email: string): Promise<void> {
  await requestJson<{ success: boolean }>("/api/auth/claw/send-code", {
    method: "POST",
    body: JSON.stringify({ email })
  });
}

export async function verifyClawLoginCode(email: string, code: string): Promise<{
  auth: ClawAuthStatus;
  syncedMailboxes: number;
}> {
  return requestJson("/api/auth/claw/verify-code", {
    method: "POST",
    body: JSON.stringify({ email, code })
  });
}

export async function refreshClawConnection(): Promise<{
  auth: ClawAuthStatus;
  syncedMailboxes: number;
}> {
  return requestJson("/api/auth/claw/refresh", {
    method: "POST"
  });
}

export async function disconnectClaw(): Promise<ClawAuthStatus> {
  return requestJson("/api/auth/claw/logout", {
    method: "POST"
  });
}

export async function fetchListeners(): Promise<ListenerSnapshot[]> {
  const data = await requestJson<{ items: ListenerSnapshot[] }>("/api/listeners");
  return data.items;
}

export async function fetchInbucketSettings(): Promise<InbucketSettings> {
  return requestJson<InbucketSettings>("/api/inbucket/settings");
}

export async function updateInbucketSettings(input: {
  baseUrl: string;
  username: string;
  password?: string;
}): Promise<InbucketSettings> {
  return requestJson<InbucketSettings>("/api/inbucket/settings", {
    method: "PUT",
    body: JSON.stringify(input)
  });
}

export async function fetchListenerSettings(): Promise<ListenerSettings> {
  return requestJson<ListenerSettings>("/api/listener-settings");
}

export async function updateListenerSettings(input: ListenerSettings): Promise<ListenerSettings> {
  return requestJson<ListenerSettings>("/api/listener-settings", {
    method: "PUT",
    body: JSON.stringify(input)
  });
}

export async function fetchDuckAccounts(): Promise<DuckAccount[]> {
  const data = await requestJson<{ items: DuckAccount[] }>("/api/duck/accounts");
  return data.items;
}

export async function fetchSystemNetworkSettings(): Promise<SystemNetworkSettings> {
  return requestJson<SystemNetworkSettings>("/api/system/network-settings");
}

export async function updateSystemNetworkSettings(input: SystemNetworkSettings): Promise<SystemNetworkSettings> {
  return requestJson<SystemNetworkSettings>("/api/system/network-settings", {
    method: "PUT",
    body: JSON.stringify(input)
  });
}

export async function fetchTelegramSettings(): Promise<TelegramSettings> {
  return requestJson<TelegramSettings>("/api/telegram/settings");
}

export async function updateTelegramSettings(input: {
  enabled?: boolean;
  botToken?: string;
  chatId?: string;
  messageFormat?: "html" | "plain";
  webhookBaseUrl?: string;
}): Promise<TelegramSettings> {
  return requestJson<TelegramSettings>("/api/telegram/settings", {
    method: "PUT",
    body: JSON.stringify(input)
  });
}

export async function installTelegramCommands(): Promise<void> {
  await requestJson<{ installed: boolean }>("/api/telegram/commands/install", { method: "POST" });
}

export async function uninstallTelegramCommands(): Promise<void> {
  await requestJson<{ installed: boolean }>("/api/telegram/commands", { method: "DELETE" });
}

export async function sendTelegramNotification(text: string): Promise<void> {
  await requestJson<{ success: boolean }>("/api/telegram/send", {
    method: "POST",
    body: JSON.stringify({ text })
  });
}

export async function fetchDuckAddressOpenAiPassword(duckAddressId: number): Promise<string> {
  const result = await requestJson<{ password: string }>(`/api/duck/addresses/${duckAddressId}/openai-password`);
  return result.password;
}

export async function updateDuckAddressOpenAiPassword(
  duckAddressId: number,
  input: { password?: string | null }
): Promise<DuckAddress> {
  return requestJson<DuckAddress>(`/api/duck/addresses/${duckAddressId}/openai-password`, {
    method: "PATCH",
    body: JSON.stringify(input)
  });
}

export async function createDuckAccount(input: {
  label: string;
  token: string;
}): Promise<DuckAccount> {
  return requestJson<DuckAccount>("/api/duck/accounts", {
    method: "POST",
    body: JSON.stringify(input)
  });
}

export async function deleteDuckAccount(id: string): Promise<void> {
  await requestJson<{ success: boolean }>(`/api/duck/accounts/${encodeURIComponent(id)}`, {
    method: "DELETE"
  });
}

export async function updateDuckAccountToken(id: string, token: string): Promise<DuckAccount> {
  return requestJson<DuckAccount>(`/api/duck/accounts/${encodeURIComponent(id)}`, {
    method: "PATCH",
    body: JSON.stringify({ token })
  });
}

export async function fetchDuckAddresses(input: {
  accountId?: string;
  limit?: number;
  offset?: number;
  keyword?: string;
} = {}): Promise<PagedResult<DuckAddress>> {
  const params = new URLSearchParams();
  if (input.accountId) params.set("accountId", input.accountId);
  params.set("limit", String(input.limit ?? 50));
  params.set("offset", String(input.offset ?? 0));
  if (input.keyword) params.set("keyword", input.keyword);
  const query = params.toString();
  return requestJson<PagedResult<DuckAddress>>(`/api/duck/addresses${query ? `?${query}` : ""}`);
}

export async function generateDuckAddress(
  accountId: string,
  input: {
    forwardingMailboxEmail?: string;
    note?: string;
  } = {}
): Promise<DuckAddress> {
  return requestJson<DuckAddress>(`/api/duck/accounts/${encodeURIComponent(accountId)}/addresses`, {
    method: "POST",
    body: JSON.stringify(input)
  });
}

export async function updateDuckAddress(
  id: number,
  input: {
    forwardingMailboxEmail?: string | null;
    note?: string | null;
  }
): Promise<DuckAddress> {
  return requestJson<DuckAddress>(`/api/duck/addresses/${id}`, {
    method: "PATCH",
    body: JSON.stringify(input)
  });
}

export async function deleteDuckAddress(id: number): Promise<void> {
  await requestJson<{ success: boolean }>(`/api/duck/addresses/${id}`, {
    method: "DELETE"
  });
}

export async function fetchPushState(): Promise<{ publicKey: string; devices: PushDevice[] }> {
  return requestJson("/api/push");
}

export async function savePushDevice(subscription: PushSubscriptionJSON, label: string): Promise<string> {
  const { id } = await requestJson<{ id: string }>("/api/push/subscriptions", {
    method: "POST",
    body: JSON.stringify({ endpoint: subscription.endpoint, keys: subscription.keys, label })
  });
  return id;
}

export async function deletePushDevice(id: string, password = adminPassword): Promise<void> {
  await requestJson<{ success: boolean }>(`/api/push/subscriptions/${id}`, { method: "DELETE" }, password);
}

export async function sendTestPush(id: string): Promise<void> {
  await requestJson<{ success: boolean }>(`/api/push/subscriptions/${id}/test`, { method: "POST" });
}
