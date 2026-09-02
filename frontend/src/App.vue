<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";

type View = "downloads" | "linkgrabber" | "settings";
type QueueView = Exclude<View, "settings">;
type Theme = "system" | "light" | "dark";
type SettingsSection = "general" | "archive" | "connections" | "accounts" | "scheduler" | "appearance" | "notifications" | "updates";

interface LinkItem {
  id: number; packageId: number; name: string; host: string; status: string; url?: string;
  enabled: boolean; running: boolean; finished: boolean; bytesLoaded: number; bytesTotal: number; speed: number; eta: number;
}
interface PackageItem {
  id: number; name: string; saveTo: string; status: string; hosts: string[]; links: LinkItem[];
  enabled: boolean; running: boolean; finished: boolean; bytesLoaded: number; bytesTotal: number; speed: number; eta: number;
}
interface Snapshot { view: QueueView; controllerState: string; paused: boolean; speed: number; packages: PackageItem[]; }
interface SystemInfo {
  endpoint: { host: string; port: number };
  update: { available: boolean; checking: boolean; updaterReady: boolean; jdRevision: number; launcherRevision: number };
}
interface ConnectionInfo { id: number; priority: number; type: string; host: string; port: number; username: string; enabled: boolean; activeDownloads: number; }
interface GeneralConfig { bindHost: string; port: number; downloadFolder: string; maxDownloads: number; maxChunks: number; speedLimitEnabled: boolean; speedLimitKiB: number; useAccounts: boolean; hashCheck: boolean; }
interface ArchiveConfig { available: boolean; customPathEnabled: boolean; customPath: string; subPathEnabled: boolean; subPath: string; deepExtraction: boolean; askForPasswords: boolean; deleteArchiveLinks: boolean; deleteArchiveFiles: string; ifFileExists: string; passwordCount: number; }
interface ScheduleEntry { id: number; name: string; enabled: boolean; action: string; actionId: string; timeType: string; timestamp: number; days: string[]; intervalHour: number; intervalMinute: number; }
interface SchedulerConfig { available: boolean; enabled: boolean; entries: ScheduleEntry[]; }
interface AccountItem { id: number; host: string; username: string; enabled: boolean; valid: boolean; checking: boolean; temporaryDisabled: boolean; status: string; error: string; accountType: string; trafficLeft: number; trafficMax: number; unlimitedTraffic: boolean; validUntil: number; }
interface AccountManagerState { available: boolean; accounts: AccountItem[]; }

const view = ref<View>("downloads");
const snapshot = ref<Snapshot | null>(null);
const system = ref<SystemInfo | null>(null);
const loading = ref(true);
const filter = ref("");
const selected = ref(new Set<string>());
const expanded = ref(new Set<number>());
const addOpen = ref(false);
const adding = ref(false);
const updating = ref(false);
const theme = ref<Theme>((localStorage.getItem("jd-local-theme") as Theme) || "system");
const connections = ref<ConnectionInfo[]>([]);
const connectionsLoading = ref(false);
const settingsSection = ref<SettingsSection>("general");
const settingsLoading = ref(false);
const generalForm = ref<GeneralConfig>({ bindHost: "127.0.0.1", port: 3129, downloadFolder: "/downloads", maxDownloads: 3, maxChunks: 1, speedLimitEnabled: false, speedLimitKiB: 0, useAccounts: true, hashCheck: true });
const archiveForm = ref<ArchiveConfig>({ available: false, customPathEnabled: false, customPath: "", subPathEnabled: false, subPath: "", deepExtraction: false, askForPasswords: true, deleteArchiveLinks: false, deleteArchiveFiles: "NO_DELETE", ifFileExists: "ASK_FOR_EACH_FILE", passwordCount: 0 });
const archiveSavedPassword = ref("");
const scheduler = ref<SchedulerConfig>({ available: false, enabled: false, entries: [] });
const schedulerActions = [
  ["START_DOWNLOAD", "Start downloads"], ["STOP_DOWNLOAD", "Stop downloads"],
  ["PAUSE_DOWNLOADS", "Pause downloads"], ["UNPAUSE_DOWNLOAD", "Resume downloads"],
  ["RECONNECT", "Reconnect"], ["RESTART", "Restart JDownloader"],
  ["DISABLE_SPEEDLIMIT", "Disable speed limit"],
] as const;
const scheduleForm = ref({ name: "Start downloads", action: "START_DOWNLOAD", time: "08:00" });
const editingSchedule = ref<ScheduleEntry | null>(null);
const scheduleEditForm = ref({ name: "", action: "START_DOWNLOAD", timeType: "SPECIFICDAYS", time: "08:00", hourlyMinute: 0, dateTime: "", days: [] as string[], intervalHour: 1, intervalMinute: 0 });
const accountManager = ref<AccountManagerState>({ available: false, accounts: [] });
const accountOpen = ref(false);
const editingAccount = ref<AccountItem | null>(null);
const accountForm = ref({ host: "", username: "", password: "" });
const notificationsEnabled = ref(localStorage.getItem("jd-local-notifications") === "true");
const notificationPermission = ref<NotificationPermission>("Notification" in window ? Notification.permission : "denied");
const connectionOpen = ref(false);
const editingConnection = ref<ConnectionInfo | null>(null);
const connectionForm = ref({ type: "HTTP", host: "", port: 8080, username: "", password: "" });
const contextMenu = ref<{ x: number; y: number; type: "package" | "link"; item: PackageItem | LinkItem } | null>(null);
const archiveOpen = ref(false);
const archivePassword = ref("");
const archivePath = ref("");
const archivePackageIds = ref<number[]>([]);
const archiveLinkIds = ref<number[]>([]);
const extracting = ref(false);
const links = ref("");
const packageName = ref("");
const destination = ref("");
const autoStart = ref(false);
const toasts = ref<{ id: number; text: string; error: boolean }[]>([]);
let toastId = 0;
let poller = 0;
let snapshotInitialized = false;
const previousLinkStates = new Map<number, { finished: boolean; state: string }>();

const darkQuery = window.matchMedia("(prefers-color-scheme: dark)");
function applyTheme() {
  const dark = theme.value === "dark" || (theme.value === "system" && darkQuery.matches);
  document.documentElement.classList.toggle("dark", dark);
  document.documentElement.style.colorScheme = dark ? "dark" : "light";
}
watch(theme, value => { localStorage.setItem("jd-local-theme", value); applyTheme(); }, { immediate: true });
darkQuery.addEventListener("change", applyTheme);

const api = async <T>(path: string, options: RequestInit = {}): Promise<T> => {
  const response = await fetch(path, {
    ...options,
    headers: options.body ? { "Content-Type": "application/json" } : undefined,
  });
  const body = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(body?.error?.message || `Request failed (${response.status})`);
  return body;
};

const queueView = computed<QueueView>(() => view.value === "linkgrabber" ? "linkgrabber" : "downloads");
const visiblePackages = computed(() => {
  const query = filter.value.trim().toLowerCase();
  return (snapshot.value?.packages || []).filter(pkg => !query || [
    pkg.name, pkg.saveTo, ...(pkg.hosts || []), ...pkg.links.map(link => `${link.name} ${link.host}`),
  ].join(" ").toLowerCase().includes(query));
});
const allLinks = computed(() => (snapshot.value?.packages || []).flatMap(pkg => pkg.links));
const loadedBytes = computed(() => (snapshot.value?.packages || []).reduce((sum, item) => sum + item.bytesLoaded, 0));
const totalBytes = computed(() => (snapshot.value?.packages || []).reduce((sum, item) => sum + item.bytesTotal, 0));
const queueProgress = computed(() => totalBytes.value ? Math.round(loadedBytes.value / totalBytes.value * 100) : 0);
const allSelected = computed(() => visiblePackages.value.length > 0 && visiblePackages.value.every(pkg => selected.value.has(key("package", pkg.id))));

function key(type: "package" | "link", id: number) { return `${type}:${id}`; }
function progress(item: PackageItem | LinkItem) { return item.bytesTotal > 0 ? Math.min(100, Math.round(item.bytesLoaded / item.bytesTotal * 100)) : 0; }
function formatBytes(bytes: number, rate = false) {
  if (!Number.isFinite(bytes) || bytes <= 0) return rate ? "0 B/s" : "—";
  const units = ["B", "KB", "MB", "GB", "TB"];
  const unit = Math.min(Math.floor(Math.log(bytes) / Math.log(1000)), units.length - 1);
  const value = bytes / 1000 ** unit;
  return `${value >= 100 || unit === 0 ? value.toFixed(0) : value.toFixed(1)} ${units[unit]}${rate ? "/s" : ""}`;
}
function formatEta(seconds: number) {
  if (!Number.isFinite(seconds) || seconds < 0) return "—";
  if (seconds < 60) return `${Math.ceil(seconds)} sec`;
  if (seconds < 3600) return `${Math.ceil(seconds / 60)} min`;
  return `${Math.floor(seconds / 3600)}h ${Math.ceil((seconds % 3600) / 60)}m`;
}
function itemState(item: PackageItem | LinkItem) {
  const text = `${item.status} ${item.running ? "running" : ""} ${item.finished ? "finished" : ""}`.toLowerCase();
  if (!item.enabled) return "disabled";
  if (text.includes("offline") || text.includes("error")) return "error";
  if (text.includes("running") || text.includes("download")) return "running";
  if (text.includes("finish")) return "finished";
  return "queued";
}
function initials(item: PackageItem | LinkItem) {
  const host = "hosts" in item ? item.hosts?.[0] : item.host;
  return (host || "JD").replace(/^www\./, "").slice(0, 2).toUpperCase();
}
function notify(text: string, error = false) {
  const id = ++toastId;
  toasts.value.push({ id, text, error });
  window.setTimeout(() => { toasts.value = toasts.value.filter(toast => toast.id !== id); }, 3500);
}
function browserNotify(title: string, body: string) {
  if (!notificationsEnabled.value || notificationPermission.value !== "granted" || !document.hidden) return;
  const notification = new Notification(title, { body, icon: "/favicon.svg", tag: `jd-local-${title}-${body}` });
  notification.onclick = () => { window.focus(); notification.close(); };
}
function announceSnapshot(next: Snapshot) {
  const current = new Map<number, { finished: boolean; state: string }>();
  next.packages.flatMap(pkg => pkg.links).forEach(link => {
    const state = itemState(link);
    const previous = previousLinkStates.get(link.id);
    if (snapshotInitialized && previous) {
      if (!previous.finished && link.finished) browserNotify("Download completed", link.name);
      else if (previous.state !== "error" && state === "error") browserNotify("Download needs attention", `${link.name}: ${link.status || "Error"}`);
    }
    current.set(link.id, { finished: link.finished, state });
  });
  previousLinkStates.clear();
  current.forEach((value, id) => previousLinkStates.set(id, value));
  snapshotInitialized = true;
}
async function toggleNotifications() {
  if (!("Notification" in window)) { notify("Browser notifications are not supported", true); return; }
  if (!notificationsEnabled.value) {
    notificationPermission.value = await Notification.requestPermission();
    if (notificationPermission.value !== "granted") { notify("Notification permission was not granted", true); return; }
    notificationsEnabled.value = true;
    localStorage.setItem("jd-local-notifications", "true");
    notify("Browser notifications enabled");
  } else {
    notificationsEnabled.value = false;
    localStorage.setItem("jd-local-notifications", "false");
    notify("Browser notifications disabled");
  }
}

async function refresh(silent = false) {
  if (!silent) loading.value = true;
  try {
    const next = await api<Snapshot>(`/api/v1/snapshot?view=${queueView.value}`);
    announceSnapshot(next);
    snapshot.value = next;
  } catch (error) {
    notify((error as Error).message, true);
  } finally {
    loading.value = false;
  }
}
async function loadSystem() {
  try {
    const previousAvailable = system.value?.update.available === true;
    system.value = await api<SystemInfo>("/api/v1/system");
    if (!previousAvailable && system.value.update.available) browserNotify("JDownloader update available", "Open Settings to update JDownloader 2.");
  }
  catch (error) { notify((error as Error).message, true); }
}
async function loadConnections() {
  connectionsLoading.value = true;
  try { connections.value = (await api<{ connections: ConnectionInfo[] }>("/api/v1/connections")).connections; }
  catch (error) { notify((error as Error).message, true); }
  finally { connectionsLoading.value = false; }
}
async function loadSettings() {
  settingsLoading.value = true;
  try {
    const result = await api<{ general: GeneralConfig; archive: ArchiveConfig; scheduler: SchedulerConfig; accounts: AccountManagerState }>("/api/v1/settings");
    generalForm.value = result.general;
    archiveForm.value = result.archive;
    scheduler.value = result.scheduler;
    accountManager.value = result.accounts;
  } catch (error) { notify((error as Error).message, true); }
  finally { settingsLoading.value = false; }
}
async function post(path: string, payload: object, message?: string) {
  await api(path, { method: "POST", body: JSON.stringify(payload) });
  if (message) notify(message);
}
async function switchView(next: View) {
  view.value = next;
  selected.value = new Set();
  filter.value = "";
  if (next === "settings") await Promise.all([loadSystem(), loadConnections(), loadSettings()]); else await refresh();
}
function toggleExpanded(id: number) {
  const next = new Set(expanded.value);
  next.has(id) ? next.delete(id) : next.add(id);
  expanded.value = next;
}
function toggleSelected(type: "package" | "link", id: number) {
  const next = new Set(selected.value);
  const value = key(type, id);
  next.has(value) ? next.delete(value) : next.add(value);
  selected.value = next;
}
function toggleAll() {
  selected.value = allSelected.value ? new Set() : new Set(visiblePackages.value.map(pkg => key("package", pkg.id)));
}
async function bulk(action: string) {
  const packageIds = [...selected.value].filter(value => value.startsWith("package:")).map(value => Number(value.split(":")[1]));
  const linkIds = [...selected.value].filter(value => value.startsWith("link:")).map(value => Number(value.split(":")[1]));
  try {
    await post("/api/v1/items", { view: queueView.value, action, packageIds, linkIds }, action === "start" && queueView.value === "linkgrabber" ? "Moved to Downloads" : "Queue updated");
    selected.value = new Set();
    await refresh(true);
  } catch (error) { notify((error as Error).message, true); }
}
async function controller(action: string) {
  try { await post("/api/v1/controller", { action }, "JDownloader state updated"); await refresh(true); }
  catch (error) { notify((error as Error).message, true); }
}
async function addLinks() {
  if (!links.value.trim()) return;
  adding.value = true;
  try {
    await post("/api/v1/links", { links: links.value, packageName: packageName.value, destinationFolder: destination.value, autoStart: autoStart.value }, "Links accepted by JDownloader");
    links.value = packageName.value = destination.value = "";
    addOpen.value = false;
    if (!autoStart.value) await switchView("linkgrabber"); else await refresh(true);
  } catch (error) { notify((error as Error).message, true); }
  finally { adding.value = false; }
}
async function updateAction(action: "check" | "open") {
  updating.value = true;
  try {
    await post("/api/v1/update", { action }, action === "open" ? "JDownloader updater opened" : "Update check started");
    window.setTimeout(loadSystem, 1200);
    window.setTimeout(loadSystem, 4000);
  } catch (error) { notify((error as Error).message, true); }
  finally { updating.value = false; }
}
function showContext(event: MouseEvent, type: "package" | "link", item: PackageItem | LinkItem) {
  const width = 224;
  const height = type === "package" ? 258 : 222;
  contextMenu.value = {
    x: Math.max(8, Math.min(event.clientX, window.innerWidth - width - 8)),
    y: Math.max(8, Math.min(event.clientY, window.innerHeight - height - 8)),
    type,
    item,
  };
}
async function contextAction(action: "start" | "enable" | "disable" | "remove" | "extract") {
  const menu = contextMenu.value;
  contextMenu.value = null;
  if (!menu) return;
  const packageIds = menu.type === "package" ? [menu.item.id] : [];
  const linkIds = menu.type === "link" ? [menu.item.id] : [];
  if (action === "extract") {
    archivePackageIds.value = packageIds;
    archiveLinkIds.value = linkIds;
    archivePassword.value = "";
    archivePath.value = "";
    archiveOpen.value = true;
    return;
  }
  try {
    await post("/api/v1/items", { view: queueView.value, action, packageIds, linkIds }, "Queue updated");
    await refresh(true);
  } catch (error) { notify((error as Error).message, true); }
}
async function extractArchive() {
  extracting.value = true;
  try {
    const result = await api<{ archives: number }>("/api/v1/archive", { method: "POST", body: JSON.stringify({
      packageIds: archivePackageIds.value, linkIds: archiveLinkIds.value,
      password: archivePassword.value, extractTo: archivePath.value,
    }) });
    archiveOpen.value = false;
    notify(`${result.archives} archive${result.archives === 1 ? "" : "s"} added to extraction queue`);
  } catch (error) { notify((error as Error).message, true); }
  finally { extracting.value = false; }
}
function openConnectionEditor(item?: ConnectionInfo) {
  editingConnection.value = item || null;
  connectionForm.value = item
    ? { type: item.type, host: item.host, port: item.port, username: item.username, password: "" }
    : { type: "HTTP", host: "", port: 8080, username: "", password: "" };
  connectionOpen.value = true;
}
async function saveConnection() {
  try {
    const action = editingConnection.value ? "edit" : "add";
    await post("/api/v1/connections", { action, id: editingConnection.value?.id, ...connectionForm.value }, editingConnection.value ? "Proxy connection updated" : "Proxy connection added");
    connectionOpen.value = false;
    editingConnection.value = null;
    connectionForm.value = { type: "HTTP", host: "", port: 8080, username: "", password: "" };
    window.setTimeout(loadConnections, action === "edit" ? 400 : 100);
  } catch (error) { notify((error as Error).message, true); }
}
async function connectionAction(item: ConnectionInfo, action: "enable" | "disable" | "remove") {
  try { await post("/api/v1/connections", { action, id: item.id }, "Connection Manager updated"); await loadConnections(); }
  catch (error) { notify((error as Error).message, true); }
}
async function changeConnectionPriority(item: ConnectionInfo, delta: -1 | 1) {
  const priority = item.priority + delta;
  if (priority < 1 || priority > connections.value.length) return;
  try {
    await post("/api/v1/connections", { action: "priority", id: item.id, priority }, `Proxy priority changed to ${priority}`);
    const reordered = [...connections.value];
    const [moved] = reordered.splice(item.id, 1);
    reordered.splice(priority - 1, 0, moved);
    connections.value = reordered.map((entry, index) => ({ ...entry, id: index, priority: index + 1 }));
    window.setTimeout(loadConnections, 350);
  } catch (error) { notify((error as Error).message, true); }
}
function openAccountEditor(item?: AccountItem) {
  editingAccount.value = item || null;
  accountForm.value = item ? { host: item.host, username: item.username, password: "" } : { host: "", username: "", password: "" };
  accountOpen.value = true;
}
async function saveAccount() {
  try {
    const action = editingAccount.value ? "edit" : "add";
    await post("/api/v1/settings", { section: "accounts", action, id: editingAccount.value?.id, ...accountForm.value }, editingAccount.value ? "Account updated" : "Account added");
    accountOpen.value = false;
    editingAccount.value = null;
    accountForm.value = { host: "", username: "", password: "" };
    await loadSettings();
  } catch (error) { notify((error as Error).message, true); }
}
async function accountAction(item: AccountItem, action: "enable" | "disable" | "remove" | "check") {
  try {
    await post("/api/v1/settings", { section: "accounts", action, id: item.id }, action === "check" ? "Account check started" : "Account Manager updated");
    await loadSettings();
    if (action === "check") { window.setTimeout(loadSettings, 1500); window.setTimeout(loadSettings, 5000); }
  } catch (error) { notify((error as Error).message, true); }
}
function accountState(item: AccountItem) {
  if (item.checking) return "Checking";
  if (!item.enabled) return "Disabled";
  if (item.temporaryDisabled) return "Temporary disabled";
  if (item.valid) return "Valid";
  return item.error || "Unchecked";
}
function accountExpiry(timestamp: number) {
  return timestamp > 0 ? new Date(timestamp).toLocaleDateString() : "No expiry data";
}
async function saveGeneralSettings() {
  try {
    await post("/api/v1/settings", { section: "general", ...generalForm.value });
    notify("General settings saved. Restart JDownloader to apply host or port changes.");
  } catch (error) { notify((error as Error).message, true); }
}
async function saveArchiveSettings() {
  try {
    await post("/api/v1/settings", { section: "archive", ...archiveForm.value, password: archiveSavedPassword.value });
    archiveSavedPassword.value = "";
    await loadSettings();
    notify("Archive Extractor settings saved");
  } catch (error) { notify((error as Error).message, true); }
}
async function schedulerAction(action: "enable" | "disable" | "enable-entry" | "disable-entry" | "remove", entry?: ScheduleEntry) {
  try {
    await post("/api/v1/settings", { section: "scheduler", action, id: entry?.id }, "Scheduler updated");
    await loadSettings();
  } catch (error) { notify((error as Error).message, true); }
}
async function addSchedule() {
  const [hour, minute] = scheduleForm.value.time.split(":").map(Number);
  try {
    await post("/api/v1/settings", { section: "scheduler", action: "add", name: scheduleForm.value.name, scheduleAction: scheduleForm.value.action, hour, minute }, "Daily schedule added");
    await loadSettings();
  } catch (error) { notify((error as Error).message, true); }
}
function scheduleTime(entry: ScheduleEntry) {
  if (entry.timeType === "CHOOSEINTERVAL") return `Every ${entry.intervalHour ? `${entry.intervalHour}h ` : ""}${entry.intervalMinute}m`;
  if (!entry.timestamp) return entry.timeType;
  return new Date(entry.timestamp * 1000).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
}
function localDateTime(date: Date) {
  const offset = date.getTimezoneOffset() * 60_000;
  return new Date(date.getTime() - offset).toISOString().slice(0, 16);
}
function openScheduleEditor(entry: ScheduleEntry) {
  const date = entry.timestamp ? new Date(entry.timestamp * 1000) : new Date();
  scheduleEditForm.value = {
    name: entry.name, action: entry.actionId, timeType: entry.timeType,
    time: `${String(date.getHours()).padStart(2, "0")}:${String(date.getMinutes()).padStart(2, "0")}`,
    hourlyMinute: date.getMinutes(), dateTime: localDateTime(date), days: [...entry.days],
    intervalHour: entry.intervalHour || 0, intervalMinute: entry.intervalMinute || 0,
  };
  editingSchedule.value = entry;
}
function toggleScheduleDay(day: string) {
  const days = scheduleEditForm.value.days;
  scheduleEditForm.value.days = days.includes(day) ? days.filter(item => item !== day) : [...days, day];
}
async function saveScheduleEdit() {
  const entry = editingSchedule.value;
  if (!entry) return;
  const form = scheduleEditForm.value;
  let timestamp = Math.floor(Date.now() / 1000);
  if (form.timeType === "ONLYONCE") timestamp = Math.floor(new Date(form.dateTime).getTime() / 1000);
  else if (form.timeType === "HOURLY") {
    const date = new Date(); date.setMinutes(form.hourlyMinute, 0, 0); timestamp = Math.floor(date.getTime() / 1000);
  } else if (form.timeType === "SPECIFICDAYS") {
    const [hour, minute] = form.time.split(":").map(Number);
    const date = new Date(); date.setHours(hour, minute, 0, 0); timestamp = Math.floor(date.getTime() / 1000);
  }
  try {
    await post("/api/v1/settings", { section: "scheduler", action: "edit", id: entry.id, name: form.name, scheduleAction: form.action, timeType: form.timeType, timestamp, days: form.timeType === "SPECIFICDAYS" ? form.days : [], intervalHour: form.intervalHour, intervalMinute: form.intervalMinute }, "Schedule updated");
    editingSchedule.value = null;
    await loadSettings();
  } catch (error) { notify((error as Error).message, true); }
}

onMounted(() => {
  refresh();
  poller = window.setInterval(() => {
    if ((document.hidden && !notificationsEnabled.value) || addOpen.value) return;
    view.value === "settings" ? loadSystem() : refresh(true);
  }, 2500);
  document.addEventListener("visibilitychange", () => { if (!document.hidden) view.value === "settings" ? loadSystem() : refresh(true); });
  document.addEventListener("click", () => { contextMenu.value = null; });
  document.addEventListener("keydown", event => { if (event.key === "Escape") contextMenu.value = null; });
});
onBeforeUnmount(() => { window.clearInterval(poller); darkQuery.removeEventListener("change", applyTheme); });
</script>

<template>
  <div class="min-h-dvh bg-jd-canvas text-slate-700 transition-colors dark:bg-[#0b1017] dark:text-slate-300">
    <header class="sticky top-0 z-40 h-14 border-b border-blue-950/20 bg-gradient-to-r from-jd-blue-dark via-jd-blue to-[#2874a9] text-white shadow-sm md:h-16 dark:border-slate-700/70 dark:from-[#101b29] dark:via-[#14263a] dark:to-[#16304a]">
      <div class="mx-auto flex h-full max-w-[1600px] items-center gap-3 px-3 sm:px-5 lg:px-8">
        <button class="flex items-center gap-2.5" aria-label="JD Local home" @click="switchView('downloads')">
          <span class="grid size-9 place-items-center rounded-lg bg-white shadow-sm">
            <svg viewBox="0 0 32 32" class="size-7 text-jd-green" aria-hidden="true"><path d="M16 4v16m0 0 6-6m-6 6-6-6M7 26h18"/></svg>
          </span>
          <span class="hidden text-left sm:block"><strong class="block text-sm leading-none">JD Local</strong><small class="mt-1 block text-[10px] text-blue-100">JDownloader 2</small></span>
        </button>
        <div class="ml-auto flex items-center gap-2">
          <span class="hidden items-center gap-2 rounded-full bg-blue-950/20 px-3 py-1.5 text-xs sm:flex"><i class="size-2 rounded-full bg-lime-300 shadow-[0_0_0_3px_rgba(190,242,100,.15)]"></i>Connected locally</span>
          <button v-if="view !== 'settings'" class="header-button" title="Refresh" @click="refresh()">
            <svg viewBox="0 0 24 24"><path d="M20 6v5h-5M4 18v-5h5M6 9a7 7 0 0 1 12-3l2 5M4 13l2 5a7 7 0 0 0 12-3"/></svg>
          </button>
          <button class="header-button" :title="`Theme: ${theme}`" @click="theme = theme === 'system' ? 'dark' : theme === 'dark' ? 'light' : 'system'">
            <svg v-if="theme === 'dark'" viewBox="0 0 24 24"><path d="M20 15.5A8.5 8.5 0 0 1 8.5 4 8.5 8.5 0 1 0 20 15.5Z"/></svg>
            <svg v-else-if="theme === 'light'" viewBox="0 0 24 24"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4m11.4 11.4 1.4 1.4M2 12h2m16 0h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/></svg>
            <svg v-else viewBox="0 0 24 24"><rect x="3" y="4" width="18" height="13" rx="2"/><path d="M8 21h8M12 17v4"/></svg>
          </button>
          <button class="header-button md:hidden" title="Settings" @click="switchView('settings')">
            <svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.9l.1.1-2.8 2.8-.1-.1a1.7 1.7 0 0 0-1.9-.3 1.7 1.7 0 0 0-1 1.6v.2h-4V21a1.7 1.7 0 0 0-1-1.6 1.7 1.7 0 0 0-1.9.3l-.1.1L4.2 17l.1-.1a1.7 1.7 0 0 0 .3-1.9A1.7 1.7 0 0 0 3 14H2.8v-4H3a1.7 1.7 0 0 0 1.6-1 1.7 1.7 0 0 0-.3-1.9L4.2 7 7 4.2l.1.1a1.7 1.7 0 0 0 1.9.3A1.7 1.7 0 0 0 10 3V2.8h4V3a1.7 1.7 0 0 0 1 1.6 1.7 1.7 0 0 0 1.9-.3l.1-.1L19.8 7l-.1.1a1.7 1.7 0 0 0-.3 1.9 1.7 1.7 0 0 0 1.6 1h.2v4H21a1.7 1.7 0 0 0-1.6 1Z"/></svg>
          </button>
        </div>
      </div>
    </header>

    <div class="mx-auto flex max-w-[1600px]">
      <aside class="sticky top-16 hidden h-[calc(100dvh-4rem)] w-56 shrink-0 border-r border-slate-200 bg-white/95 p-4 backdrop-blur md:flex md:flex-col dark:border-slate-800 dark:bg-[#101720]/95">
        <p class="mb-2 px-3 text-[10px] font-bold uppercase tracking-[.16em] text-slate-400">JDownloader</p>
        <nav class="space-y-1">
          <button class="side-nav" :class="{ active: view === 'downloads' }" @click="switchView('downloads')"><svg viewBox="0 0 24 24"><path d="M12 3v11m0 0 4-4m-4 4-4-4M5 19h14"/></svg><span>Downloads</span><b>{{ snapshot?.packages.length || 0 }}</b></button>
          <button class="side-nav" :class="{ active: view === 'linkgrabber' }" @click="switchView('linkgrabber')"><svg viewBox="0 0 24 24"><path d="M10 13a5 5 0 0 0 7 .1l2-2A5 5 0 0 0 12 4l-1 1M14 11a5 5 0 0 0-7-.1l-2 2A5 5 0 0 0 12 20l1-1"/></svg><span>LinkGrabber</span></button>
          <button class="side-nav" :class="{ active: view === 'settings' }" @click="switchView('settings')"><svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="3"/><path d="M19 15a2 2 0 0 0 .4 2l-2.4 2.4a2 2 0 0 0-2-.4 2 2 0 0 0-1 1.8v.2h-4v-.2A2 2 0 0 0 9 19a2 2 0 0 0-2 .4L4.6 17A2 2 0 0 0 5 15a2 2 0 0 0-1.8-1H3v-4h.2A2 2 0 0 0 5 9a2 2 0 0 0-.4-2L7 4.6A2 2 0 0 0 9 5a2 2 0 0 0 1-1.8V3h4v.2A2 2 0 0 0 15 5a2 2 0 0 0 2-.4L19.4 7A2 2 0 0 0 19 9a2 2 0 0 0 1.8 1h.2v4h-.2A2 2 0 0 0 19 15Z"/></svg><span>Settings</span></button>
        </nav>
        <div class="mt-auto rounded-xl border border-slate-200 bg-slate-50 p-3 text-xs text-slate-500 dark:border-slate-800 dark:bg-slate-900/70 dark:text-slate-400"><strong class="mb-1 block text-slate-700 dark:text-slate-200">Local connection</strong>No account or cloud connection required.</div>
      </aside>

      <main class="min-w-0 flex-1 px-3 pb-24 pt-4 sm:px-5 sm:pt-6 lg:px-8 lg:pb-10">
        <template v-if="view !== 'settings'">
          <section class="mb-4 flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
            <div><p class="text-xs font-semibold text-jd-blue">JDownloader 2</p><h1 class="text-2xl font-bold tracking-tight text-slate-800 sm:text-3xl">{{ view === 'downloads' ? 'Downloads' : 'LinkGrabber' }}</h1></div>
            <button class="primary-button self-start sm:self-auto" @click="addOpen = true"><svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>Add links</button>
          </section>

          <section class="mb-4 grid grid-cols-2 gap-2 lg:grid-cols-4">
            <article class="metric"><span>Download speed</span><strong>{{ formatBytes(snapshot?.speed || 0, true) }}</strong><small>{{ allLinks.filter(item => item.running).length }} active links</small></article>
            <article class="metric"><span>Overall progress</span><strong>{{ queueProgress }}%</strong><small>{{ formatBytes(loadedBytes) }} complete</small></article>
            <article class="metric"><span>Remaining</span><strong>{{ formatBytes(Math.max(0, totalBytes - loadedBytes)) }}</strong><small>{{ formatBytes(totalBytes) }} total</small></article>
            <article class="metric"><span>Queue</span><strong>{{ snapshot?.packages.length || 0 }} <em>/ {{ allLinks.length }}</em></strong><small>packages / links</small></article>
          </section>

          <section class="queue-panel overflow-hidden rounded-xl border border-slate-200 bg-white shadow-card">
            <div class="flex flex-wrap items-center gap-2 border-b border-slate-200 bg-slate-50/80 p-2.5 sm:p-3">
              <label class="search-box order-1 flex-1 sm:max-w-sm"><svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="7"/><path d="m20 20-4-4"/></svg><input v-model="filter" type="search" placeholder="Filter packages and links" /></label>
              <div class="order-2 ml-auto flex gap-1">
                <button class="tool-button" :class="{ active: snapshot?.paused }" @click="controller(snapshot?.paused ? 'resume' : 'pause')"><svg v-if="!snapshot?.paused" viewBox="0 0 24 24"><path d="M9 6v12M15 6v12"/></svg><svg v-else viewBox="0 0 24 24"><path d="m9 6 9 6-9 6Z"/></svg><span class="hidden sm:inline">{{ snapshot?.paused ? 'Resume' : 'Pause' }}</span></button>
                <button class="tool-button" @click="controller(snapshot?.controllerState?.toLowerCase().includes('stop') ? 'start' : 'stop')"><svg viewBox="0 0 24 24"><rect x="7" y="7" width="10" height="10"/></svg><span class="hidden sm:inline">Stop</span></button>
              </div>
              <div class="order-3 flex w-full items-center gap-1 overflow-x-auto border-t border-slate-200 pt-2 sm:w-auto sm:border-0 sm:pt-0">
                <button class="tool-button shrink-0" @click="toggleAll"><span class="checkbox" :class="{ checked: allSelected }"></span>{{ selected.size ? `${selected.size} selected` : 'Select all' }}</button>
                <button class="tool-button shrink-0" :disabled="!selected.size" @click="bulk('start')"><svg viewBox="0 0 24 24"><path d="m9 6 9 6-9 6Z"/></svg>{{ view === 'linkgrabber' ? 'Move' : 'Start' }}</button>
                <button class="tool-button shrink-0" :disabled="!selected.size" @click="bulk('enable')">Enable</button>
                <button class="tool-button shrink-0 text-red-600" :disabled="!selected.size" @click="bulk('remove')">Remove</button>
              </div>
            </div>

            <div class="data-header"><span>Name</span><span>Status</span><span>Size</span><span>Progress</span><span>Speed</span><span>ETA</span></div>
            <div v-if="loading" class="divide-y divide-slate-100 p-3"><div v-for="item in 4" :key="item" class="skeleton-row"></div></div>
            <div v-else-if="!visiblePackages.length" class="grid min-h-80 place-items-center px-5 py-14 text-center"><div><span class="mx-auto mb-4 grid size-16 place-items-center rounded-2xl bg-blue-50 text-jd-blue"><svg viewBox="0 0 24 24" class="size-8"><path d="M5 8h14v11H5zM8 5h8l2 3H6zM9 13h6"/></svg></span><h2 class="text-lg font-bold text-slate-800">Nothing here yet</h2><p class="mt-1 text-sm text-slate-500">Add links and JDownloader will take it from here.</p><button class="primary-button mt-5" @click="addOpen = true">Add your first links</button></div></div>
            <div v-else class="divide-y divide-slate-200">
              <article v-for="pkg in visiblePackages" :key="pkg.id" class="package-group" @contextmenu.prevent="showContext($event, 'package', pkg)">
                <div class="data-row group">
                  <div class="name-column">
                    <button class="expand-button" :class="{ open: expanded.has(pkg.id) }" :aria-label="expanded.has(pkg.id) ? 'Collapse package' : 'Expand package'" @click="toggleExpanded(pkg.id)"><svg viewBox="0 0 24 24"><path d="m9 6 6 6-6 6"/></svg></button>
                    <button class="checkbox" :class="{ checked: selected.has(key('package', pkg.id)) }" aria-label="Select package" @click="toggleSelected('package', pkg.id)"></button>
                    <span class="host-icon" :class="itemState(pkg)">{{ initials(pkg) }}</span>
                    <span class="min-w-0"><strong>{{ pkg.name }}</strong><small>{{ pkg.hosts?.join(', ') || `${pkg.links.length} links` }} · {{ pkg.saveTo || 'Default folder' }}</small></span>
                  </div>
                  <div class="status-column" :class="itemState(pkg)"><i></i><span>{{ pkg.status || (pkg.enabled ? 'Queued' : 'Disabled') }}</span></div>
                  <div class="data-value">{{ formatBytes(pkg.bytesTotal) }}</div>
                  <div class="progress-column"><progress :value="progress(pkg)" max="100"></progress><span>{{ progress(pkg) }}%</span></div>
                  <div class="data-value">{{ formatBytes(pkg.speed, true) }}</div>
                  <div class="data-value">{{ formatEta(pkg.eta) }}</div>
                </div>
                <div v-if="expanded.has(pkg.id)" class="children">
                  <div v-for="link in pkg.links" :key="link.id" class="data-row child-row" @contextmenu.stop.prevent="showContext($event, 'link', link)">
                    <div class="name-column"><span class="indent"></span><button class="checkbox" :class="{ checked: selected.has(key('link', link.id)) }" aria-label="Select link" @click="toggleSelected('link', link.id)"></button><span class="host-icon small">{{ initials(link) }}</span><span class="min-w-0"><strong>{{ link.name }}</strong><small>{{ link.host || link.url || 'Link' }}</small></span></div>
                    <div class="status-column" :class="itemState(link)"><i></i><span>{{ link.status }}</span></div><div class="data-value">{{ formatBytes(link.bytesTotal) }}</div><div class="progress-column"><progress :value="progress(link)" max="100"></progress><span>{{ progress(link) }}%</span></div><div class="data-value">{{ formatBytes(link.speed, true) }}</div><div class="data-value">{{ formatEta(link.eta) }}</div>
                  </div>
                  <div v-if="!pkg.links.length" class="px-16 py-4 text-xs text-slate-400">No child links returned.</div>
                </div>
              </article>
            </div>
          </section>
        </template>

        <template v-else>
          <section class="mb-5"><p class="text-xs font-semibold text-jd-blue">JD Local Web UI</p><h1 class="text-2xl font-bold tracking-tight text-slate-800 sm:text-3xl">Settings</h1><p class="mt-1 text-sm text-slate-500">Configure JDownloader and its local extensions.</p></section>
          <div class="settings-workspace">
            <nav class="settings-nav" aria-label="Settings sections">
              <button v-for="item in ([['general','General'],['archive','Archive Extractor'],['connections','Connections'],['accounts','Accounts'],['scheduler','Scheduler'],['appearance','Appearance'],['notifications','Notifications'],['updates','Updates']] as [SettingsSection,string][] )" :key="item[0]" :class="{ active: settingsSection === item[0] }" @click="settingsSection = item[0]"><span>{{ item[1].slice(0, 1) }}</span>{{ item[1] }}</button>
            </nav>
            <div class="settings-content">
              <div v-if="settingsLoading" class="settings-loading">Loading JDownloader settings…</div>

              <form v-else-if="settingsSection === 'general'" class="settings-stack" @submit.prevent="saveGeneralSettings">
                <section class="settings-card"><div class="settings-heading"><span class="settings-icon"><svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3a15 15 0 0 1 0 18M12 3a15 15 0 0 0 0 18"/></svg></span><div><h2>Web interface</h2><p>Local server endpoint</p></div><span class="warning-pill ml-auto">No authentication</span></div><div class="settings-form-grid"><label class="field-label">Bind host<input v-model="generalForm.bindHost" required /></label><label class="field-label">Port<input v-model.number="generalForm.port" type="number" min="1" max="65535" required /></label></div><p class="settings-note">The WebUI keeps using {{ system?.endpoint.host }}:{{ system?.endpoint.port }} until JDownloader restarts.</p></section>
                <section class="settings-card"><div class="settings-heading"><span class="settings-icon green"><svg viewBox="0 0 24 24"><path d="M12 3v11m0 0 4-4m-4 4-4-4M5 19h14"/></svg></span><div><h2>Download defaults</h2><p>JDownloader General Settings</p></div></div><div class="settings-form-grid"><label class="field-label wide">Default download folder<input v-model="generalForm.downloadFolder" required /></label><label class="field-label">Simultaneous downloads<input v-model.number="generalForm.maxDownloads" type="number" min="1" max="100" /></label><label class="field-label">Chunks per download<input v-model.number="generalForm.maxChunks" type="number" min="1" max="20" /></label><label class="field-label">Speed limit (KiB/s)<input v-model.number="generalForm.speedLimitKiB" type="number" min="0" /></label></div><div class="setting-switches"><label><span><strong>Enable speed limit</strong><small>Apply the limit above</small></span><input v-model="generalForm.speedLimitEnabled" type="checkbox" class="toggle" /></label><label><span><strong>Use premium accounts</strong><small>Use available Account Manager entries</small></span><input v-model="generalForm.useAccounts" type="checkbox" class="toggle" /></label><label><span><strong>Verify file hashes</strong><small>Check downloaded files when hashes exist</small></span><input v-model="generalForm.hashCheck" type="checkbox" class="toggle" /></label></div></section>
                <div class="settings-savebar"><span>Changes are written to JDownloader’s native config.</span><button class="primary-button">Save general settings</button></div>
              </form>

              <form v-else-if="settingsSection === 'archive'" class="settings-stack" @submit.prevent="saveArchiveSettings">
                <section v-if="!archiveForm.available" class="settings-card unavailable-card"><h2>Archive Extractor is unavailable</h2><p>Enable the Archive Extractor extension in JDownloader first.</p></section>
                <template v-else><section class="settings-card"><div class="settings-heading"><span class="settings-icon amber"><svg viewBox="0 0 24 24"><path d="M5 8h14v11H5zM8 5h8l2 3H6zM9 12h6M12 9v6"/></svg></span><div><h2>Extraction destination</h2><p>Native Archive Extractor settings</p></div></div><div class="setting-switches compact"><label><span><strong>Use a custom extraction folder</strong><small>Override the archive’s download folder</small></span><input v-model="archiveForm.customPathEnabled" type="checkbox" class="toggle" /></label></div><label class="field-label mt-4">Custom extraction folder<input v-model="archiveForm.customPath" :disabled="!archiveForm.customPathEnabled" placeholder="/downloads/extracted" /></label><div class="setting-switches compact mt-4"><label><span><strong>Create a subfolder</strong><small>Supports JDownloader package variables</small></span><input v-model="archiveForm.subPathEnabled" type="checkbox" class="toggle" /></label></div><label class="field-label mt-4">Subfolder pattern<input v-model="archiveForm.subPath" :disabled="!archiveForm.subPathEnabled" placeholder="<jd:packagename>" /></label></section>
                <section class="settings-card"><div class="settings-heading"><span class="settings-icon violet"><svg viewBox="0 0 24 24"><path d="m7 12 3 3 7-7M4 4h16v16H4z"/></svg></span><div><h2>Extraction behavior</h2><p>Passwords, cleanup, and conflicts</p></div></div><div class="settings-form-grid"><label class="field-label">After extraction<select v-model="archiveForm.deleteArchiveFiles"><option value="NO_DELETE">Keep archive files</option><option value="RECYCLE">Move archives to recycle bin</option><option value="NULL">Delete archive files</option></select></label><label class="field-label">If a file exists<select v-model="archiveForm.ifFileExists"><option value="ASK_FOR_EACH_FILE">Ask for each file</option><option value="AUTO_RENAME">Auto rename</option><option value="OVERWRITE_FILE">Overwrite</option><option value="SKIP_FILE">Skip</option></select></label><label class="field-label wide">Add password to password list <span>write-only · {{ archiveForm.passwordCount }} saved</span><input v-model="archiveSavedPassword" type="password" autocomplete="new-password" placeholder="Leave empty to keep list unchanged" /></label></div><div class="setting-switches"><label><span><strong>Deep extraction</strong><small>Extract archives found inside archives</small></span><input v-model="archiveForm.deepExtraction" type="checkbox" class="toggle" /></label><label><span><strong>Ask for unknown passwords</strong><small>Show JDownloader’s password prompt</small></span><input v-model="archiveForm.askForPasswords" type="checkbox" class="toggle" /></label><label><span><strong>Remove download links</strong><small>Remove archive links after successful extraction</small></span><input v-model="archiveForm.deleteArchiveLinks" type="checkbox" class="toggle" /></label></div></section><div class="settings-savebar"><span>These values are shared with JDownloader’s Archive Extractor.</span><button class="primary-button">Save extractor settings</button></div></template>
              </form>

              <div v-else-if="settingsSection === 'connections'" class="settings-stack"><section class="settings-card"><div class="settings-heading"><span class="settings-icon amber"><svg viewBox="0 0 24 24"><path d="M5 12a7 7 0 0 1 14 0M8 12a4 4 0 0 1 8 0M12 12v7M9 19h6"/></svg></span><div class="min-w-0"><h2>Connection Manager</h2><p>Top entries have higher priority</p></div><button class="secondary-button ml-auto" @click="openConnectionEditor()"><svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>Add proxy</button></div><div v-if="connectionsLoading" class="settings-loading">Loading connections…</div><div v-else-if="!connections.length" class="settings-loading">No connections returned by JDownloader.</div><div v-else class="connection-list"><article v-for="item in connections" :key="`${item.id}-${item.host}`"><span class="priority-number">{{ item.priority }}</span><div class="priority-controls"><button :disabled="item.priority === 1" title="Higher priority" @click="changeConnectionPriority(item, -1)">↑</button><button :disabled="item.priority === connections.length" title="Lower priority" @click="changeConnectionPriority(item, 1)">↓</button></div><span class="connection-type">{{ item.type }}</span><div class="min-w-0 flex-1"><strong>{{ item.host ? `${item.host}:${item.port}` : 'Direct connection' }}</strong><small>{{ item.username || 'No username' }} · {{ item.activeDownloads }} active downloads</small></div><span class="status-pill" :class="{ muted: !item.enabled }">{{ item.enabled ? 'Enabled' : 'Disabled' }}</span><button v-if="!['DIRECT','NONE'].includes(item.type)" class="connection-action" title="Edit" @click="openConnectionEditor(item)"><svg viewBox="0 0 24 24"><path d="M4 20h4L19 9l-4-4L4 16v4M13.5 6.5l4 4"/></svg></button><button class="connection-action" :title="item.enabled ? 'Disable' : 'Enable'" @click="connectionAction(item, item.enabled ? 'disable' : 'enable')"><svg viewBox="0 0 24 24"><path d="M12 2v10M6.3 5.3a8 8 0 1 0 11.4 0"/></svg></button><button v-if="!['DIRECT','NONE'].includes(item.type)" class="connection-action danger" title="Remove" @click="connectionAction(item, 'remove')"><svg viewBox="0 0 24 24"><path d="M4 7h16M9 7V4h6v3m-8 0 1 13h8l1-13"/></svg></button></article></div><p class="settings-note">Use the arrows to change proxy priority. Edit keeps the saved password when the password field is empty.</p></section></div>

              <div v-else-if="settingsSection === 'accounts'" class="settings-stack"><section v-if="!accountManager.available" class="settings-card unavailable-card"><h2>Account Manager is unavailable</h2><p>JDownloader’s account controller could not be loaded.</p></section><section v-else class="settings-card"><div class="settings-heading"><span class="settings-icon violet"><svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/></svg></span><div class="min-w-0"><h2>Account Manager</h2><p>Premium and free download accounts</p></div><button class="secondary-button ml-auto" @click="openAccountEditor()"><svg viewBox="0 0 24 24"><path d="M12 5v14M5 12h14"/></svg>Add account</button></div><div v-if="!accountManager.accounts.length" class="settings-loading">No accounts configured.</div><div v-else class="account-list"><article v-for="item in accountManager.accounts" :key="item.id"><span class="account-avatar">{{ item.host.slice(0, 2).toUpperCase() }}</span><div class="account-main"><strong>{{ item.host }}</strong><small>{{ item.username }} · {{ item.accountType || 'Account' }}</small><p>{{ item.status || item.error || accountState(item) }}</p></div><div class="account-usage"><strong>{{ item.unlimitedTraffic ? 'Unlimited' : formatBytes(item.trafficLeft) }}</strong><small>{{ accountExpiry(item.validUntil) }}</small></div><span class="status-pill" :class="{ muted: !item.enabled || !item.valid, available: item.valid && item.enabled }">{{ accountState(item) }}</span><div class="account-actions"><button class="connection-action" title="Check account" :disabled="item.checking" @click="accountAction(item, 'check')"><svg viewBox="0 0 24 24"><path d="M20 6v5h-5M4 18v-5h5M6 9a7 7 0 0 1 12-3l2 5M4 13l2 5a7 7 0 0 0 12-3"/></svg></button><button class="connection-action" title="Edit" @click="openAccountEditor(item)"><svg viewBox="0 0 24 24"><path d="M4 20h4L19 9l-4-4L4 16v4M13.5 6.5l4 4"/></svg></button><button class="connection-action" :title="item.enabled ? 'Disable' : 'Enable'" @click="accountAction(item, item.enabled ? 'disable' : 'enable')"><svg viewBox="0 0 24 24"><path d="M12 2v10M6.3 5.3a8 8 0 1 0 11.4 0"/></svg></button><button class="connection-action danger" title="Remove" @click="accountAction(item, 'remove')"><svg viewBox="0 0 24 24"><path d="M4 7h16M9 7V4h6v3m-8 0 1 13h8l1-13"/></svg></button></div></article></div><p class="settings-note">Passwords are write-only and never returned by the local API.</p></section></div>

              <div v-else-if="settingsSection === 'scheduler'" class="settings-stack"><section v-if="!scheduler.available" class="settings-card unavailable-card"><h2>Scheduler is not installed</h2><p>Install JDownloader’s Scheduler extension to manage schedules here.</p></section><template v-else><section class="settings-card"><div class="settings-heading"><span class="settings-icon green"><svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg></span><div><h2>Scheduler</h2><p>JDownloader Scheduler extension</p></div><button class="toggle-button ml-auto" :class="{ active: scheduler.enabled }" :aria-pressed="scheduler.enabled" @click="schedulerAction(scheduler.enabled ? 'disable' : 'enable')"><i></i></button></div><template v-if="scheduler.enabled"><form class="schedule-add" @submit.prevent="addSchedule"><label class="field-label">Name<input v-model="scheduleForm.name" required /></label><label class="field-label">Daily action<select v-model="scheduleForm.action"><option v-for="action in schedulerActions" :key="action[0]" :value="action[0]">{{ action[1] }}</option></select></label><label class="field-label">Time<input v-model="scheduleForm.time" type="time" required /></label><button class="primary-button">Add schedule</button></form><div v-if="!scheduler.entries.length" class="settings-loading">No schedules yet.</div><div v-else class="schedule-list"><article v-for="entry in scheduler.entries" :key="entry.id"><span class="schedule-time">{{ scheduleTime(entry) }}</span><div><strong>{{ entry.name }}</strong><small>{{ entry.action || entry.actionId }} · {{ entry.timeType === 'SPECIFICDAYS' && entry.days.length === 7 ? 'Daily' : entry.timeType }}</small></div><span class="status-pill" :class="{ muted: !entry.enabled }">{{ entry.enabled ? 'Enabled' : 'Disabled' }}</span><button class="connection-action" title="Edit" @click="openScheduleEditor(entry)"><svg viewBox="0 0 24 24"><path d="M4 20h4L19 9l-4-4L4 16v4M13.5 6.5l4 4"/></svg></button><button class="connection-action" @click="schedulerAction(entry.enabled ? 'disable-entry' : 'enable-entry', entry)"><svg viewBox="0 0 24 24"><path d="M12 2v10M6.3 5.3a8 8 0 1 0 11.4 0"/></svg></button><button class="connection-action danger" @click="schedulerAction('remove', entry)"><svg viewBox="0 0 24 24"><path d="M4 7h16M9 7V4h6v3m-8 0 1 13h8l1-13"/></svg></button></article></div></template><p v-else class="settings-note">Enable Scheduler to create and manage entries.</p></section></template></div>

              <div v-else-if="settingsSection === 'appearance'" class="settings-stack"><section class="settings-card"><div class="settings-heading"><span class="settings-icon violet"><svg viewBox="0 0 24 24"><path d="M20 15.5A8.5 8.5 0 0 1 8.5 4 8.5 8.5 0 1 0 20 15.5Z"/></svg></span><div><h2>Appearance</h2><p>Stored only in this browser</p></div></div><div class="theme-picker"><button :class="{ active: theme === 'system' }" @click="theme = 'system'"><svg viewBox="0 0 24 24"><rect x="3" y="4" width="18" height="13" rx="2"/><path d="M8 21h8M12 17v4"/></svg><span>System</span></button><button :class="{ active: theme === 'light' }" @click="theme = 'light'"><svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M2 12h2m16 0h2"/></svg><span>Light</span></button><button :class="{ active: theme === 'dark' }" @click="theme = 'dark'"><svg viewBox="0 0 24 24"><path d="M20 15.5A8.5 8.5 0 0 1 8.5 4 8.5 8.5 0 1 0 20 15.5Z"/></svg><span>Dark</span></button></div><p class="settings-note">System mode follows your operating system automatically.</p></section></div>

              <div v-else-if="settingsSection === 'notifications'" class="settings-stack"><section class="settings-card"><div class="settings-heading"><span class="settings-icon rose"><svg viewBox="0 0 24 24"><path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9M10 21h4"/></svg></span><div><h2>Notifications</h2><p>Completion, errors, and updates</p></div></div><div class="notification-setting"><div><strong>Browser notifications</strong><small>{{ notificationPermission === 'denied' ? 'Blocked by this browser' : notificationsEnabled ? 'Active while this page is open' : 'Permission required' }}</small></div><button class="toggle-button" :class="{ active: notificationsEnabled }" @click="toggleNotifications"><i></i></button></div><ul class="notification-events"><li><i></i>Download completed</li><li><i></i>Download error or offline state</li><li><i></i>JDownloader update available</li></ul><p class="settings-note">Notifications appear while this WebUI is open in the background. Data never leaves your browser.</p></section></div>

              <div v-else class="settings-stack"><section class="settings-card"><div class="settings-heading"><span class="settings-icon green"><svg viewBox="0 0 24 24"><path d="M20 6v5h-5M4 18v-5h5M6 9a7 7 0 0 1 12-3l2 5M4 13l2 5a7 7 0 0 0 12-3"/></svg></span><div><h2>JDownloader updates</h2><p>Use the built-in updater</p></div></div><dl class="settings-list"><div><dt>Status</dt><dd><span class="status-pill" :class="{ available: system?.update.available }">{{ system?.update.checking ? 'Checking…' : system?.update.available ? 'Update available' : 'Up to date' }}</span></dd></div><div><dt>Core revision</dt><dd>{{ system?.update.jdRevision || '—' }}</dd></div><div><dt>Launcher revision</dt><dd>{{ system?.update.launcherRevision || '—' }}</dd></div></dl><div class="mt-5 flex flex-col gap-2 sm:flex-row"><button class="secondary-button flex-1" :disabled="updating || !system?.update.updaterReady" @click="updateAction('check')">Check for updates</button><button class="primary-button flex-1" :disabled="updating || !system?.update.updaterReady" @click="updateAction('open')">Update JDownloader 2</button></div></section></div>
            </div>
          </div>
        </template>
      </main>
    </div>

    <nav class="mobile-bar fixed inset-x-0 bottom-0 z-40 grid h-17 grid-cols-3 border-t border-slate-200 bg-white/95 px-2 pb-[env(safe-area-inset-bottom)] shadow-[0_-8px_30px_rgba(15,23,42,.08)] backdrop-blur md:hidden">
      <button class="mobile-nav" :class="{ active: view === 'downloads' }" @click="switchView('downloads')"><svg viewBox="0 0 24 24"><path d="M12 3v11m0 0 4-4m-4 4-4-4M5 19h14"/></svg><span>Downloads</span></button>
      <button class="mobile-nav" :class="{ active: view === 'linkgrabber' }" @click="switchView('linkgrabber')"><svg viewBox="0 0 24 24"><path d="M10 13a5 5 0 0 0 7 .1l2-2A5 5 0 0 0 12 4l-1 1M14 11a5 5 0 0 0-7-.1l-2 2A5 5 0 0 0 12 20l1-1"/></svg><span>LinkGrabber</span></button>
      <button class="mobile-nav" :class="{ active: view === 'settings' }" @click="switchView('settings')"><svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="3"/><path d="M19 15a2 2 0 0 0 .4 2l-2.4 2.4a2 2 0 0 0-2-.4 2 2 0 0 0-1 1.8v.2h-4v-.2A2 2 0 0 0 9 19a2 2 0 0 0-2 .4L4.6 17A2 2 0 0 0 5 15a2 2 0 0 0-1.8-1H3v-4h.2A2 2 0 0 0 5 9a2 2 0 0 0-.4-2L7 4.6A2 2 0 0 0 9 5a2 2 0 0 0 1-1.8V3h4v.2A2 2 0 0 0 15 5a2 2 0 0 0 2-.4L19.4 7A2 2 0 0 0 19 9a2 2 0 0 0 1.8 1h.2v4h-.2A2 2 0 0 0 19 15Z"/></svg><span>Settings</span></button>
    </nav>

    <div v-if="contextMenu" class="context-menu" :style="{ left: `${contextMenu.x}px`, top: `${contextMenu.y}px` }" @click.stop>
      <div class="context-title"><span class="host-icon small">{{ initials(contextMenu.item) }}</span><span><strong>{{ contextMenu.item.name }}</strong><small>{{ contextMenu.type === 'package' ? 'Package actions' : 'File actions' }}</small></span></div>
      <button @click="contextAction('start')"><svg viewBox="0 0 24 24"><path d="m9 6 9 6-9 6Z"/></svg>{{ view === 'linkgrabber' ? 'Move to Downloads' : 'Force start' }}</button>
      <button @click="contextAction(contextMenu.item.enabled ? 'disable' : 'enable')"><svg viewBox="0 0 24 24"><path d="M12 2v10M6.3 5.3a8 8 0 1 0 11.4 0"/></svg>{{ contextMenu.item.enabled ? 'Disable' : 'Enable' }}</button>
      <button v-if="view === 'downloads'" @click="contextAction('extract')"><svg viewBox="0 0 24 24"><path d="M5 8h14v11H5zM8 5h8l2 3H6zM9 12h6M12 9v6"/></svg>Extract archive…</button>
      <hr />
      <button class="danger" @click="contextAction('remove')"><svg viewBox="0 0 24 24"><path d="M4 7h16M9 7V4h6v3m-8 0 1 13h8l1-13"/></svg>Remove</button>
    </div>

    <div v-if="archiveOpen" class="modal-backdrop" @mousedown.self="archiveOpen = false">
      <form class="modal-card sm:max-w-lg" @submit.prevent="extractArchive">
        <div class="modal-heading"><span class="settings-icon amber"><svg viewBox="0 0 24 24"><path d="M5 8h14v11H5zM8 5h8l2 3H6zM9 12h6M12 9v6"/></svg></span><div><p>Archive Extractor</p><h2>Extract selected archive</h2></div><button type="button" class="close-button ml-auto" @click="archiveOpen = false">×</button></div>
        <div class="space-y-4 p-4 sm:p-6"><label class="field-label">Archive password <span>optional</span><input v-model="archivePassword" type="password" autocomplete="off" placeholder="Password for encrypted archive" /></label><label class="field-label">Extract to folder <span>optional</span><input v-model="archivePath" placeholder="Use JDownloader default" /></label><div class="rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs leading-relaxed text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-200">The installed Archive Extractor extension will detect multipart archives and add them to its extraction queue.</div></div>
        <div class="modal-actions"><button type="button" class="secondary-button flex-1 sm:flex-none" @click="archiveOpen = false">Cancel</button><button class="primary-button flex-1 sm:flex-none" :disabled="extracting">{{ extracting ? 'Queuing…' : 'Extract archive' }}</button></div>
      </form>
    </div>

    <div v-if="connectionOpen" class="modal-backdrop" @mousedown.self="connectionOpen = false">
      <form class="modal-card sm:max-w-xl" @submit.prevent="saveConnection">
        <div class="modal-heading"><span class="settings-icon"><svg viewBox="0 0 24 24"><path d="M5 12a7 7 0 0 1 14 0M8 12a4 4 0 0 1 8 0M12 12v7M9 19h6"/></svg></span><div><p>Connection Manager</p><h2>{{ editingConnection ? 'Edit proxy connection' : 'Add proxy connection' }}</h2></div><button type="button" class="close-button ml-auto" @click="connectionOpen = false">×</button></div>
        <div class="grid gap-4 p-4 sm:grid-cols-2 sm:p-6"><label class="field-label">Proxy type<select v-model="connectionForm.type"><option>HTTP</option><option>HTTPS</option><option>SOCKS4</option><option>SOCKS4A</option><option>SOCKS5</option></select></label><label class="field-label">Port<input v-model.number="connectionForm.port" type="number" min="1" max="65535" required /></label><label class="field-label sm:col-span-2">Host<input v-model="connectionForm.host" required placeholder="proxy.example.com" /></label><label class="field-label">Username <span>optional</span><input v-model="connectionForm.username" autocomplete="username" /></label><label class="field-label">Password <span>{{ editingConnection ? 'leave empty to keep current' : 'optional' }}</span><input v-model="connectionForm.password" type="password" autocomplete="new-password" /></label><p v-if="editingConnection?.activeDownloads" class="sm:col-span-2 text-xs text-amber-600">This connection has active downloads and cannot be edited until they finish or stop.</p></div>
        <div class="modal-actions"><button type="button" class="secondary-button flex-1 sm:flex-none" @click="connectionOpen = false">Cancel</button><button class="primary-button flex-1 sm:flex-none" :disabled="!!editingConnection?.activeDownloads">{{ editingConnection ? 'Save connection' : 'Add connection' }}</button></div>
      </form>
    </div>

    <div v-if="accountOpen" class="modal-backdrop" @mousedown.self="accountOpen = false">
      <form class="modal-card sm:max-w-xl" @submit.prevent="saveAccount">
        <div class="modal-heading"><span class="settings-icon violet"><svg viewBox="0 0 24 24"><circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/></svg></span><div><p>Account Manager</p><h2>{{ editingAccount ? 'Edit account' : 'Add download account' }}</h2></div><button type="button" class="close-button ml-auto" @click="accountOpen = false">×</button></div>
        <div class="grid gap-4 p-4 sm:grid-cols-2 sm:p-6"><label class="field-label sm:col-span-2">Host or service<input v-model="accountForm.host" :disabled="!!editingAccount" required placeholder="example.com" /></label><label class="field-label">Username or email<input v-model="accountForm.username" autocomplete="username" required /></label><label class="field-label">Password <span>{{ editingAccount ? 'leave empty to keep current' : 'required' }}</span><input v-model="accountForm.password" type="password" autocomplete="new-password" :required="!editingAccount" /></label><div class="sm:col-span-2 rounded-xl border border-blue-200 bg-blue-50 p-3 text-xs leading-relaxed text-blue-800 dark:border-blue-900/50 dark:bg-blue-950/30 dark:text-blue-200">Use the host supported by JDownloader’s plugin, such as <strong>rapidgator.net</strong>. Credentials remain on this JDownloader installation.</div></div>
        <div class="modal-actions"><button type="button" class="secondary-button flex-1 sm:flex-none" @click="accountOpen = false">Cancel</button><button class="primary-button flex-1 sm:flex-none">{{ editingAccount ? 'Save account' : 'Add account' }}</button></div>
      </form>
    </div>

    <div v-if="editingSchedule" class="modal-backdrop" @mousedown.self="editingSchedule = null">
      <form class="modal-card sm:max-w-2xl" @submit.prevent="saveScheduleEdit">
        <div class="modal-heading"><span class="settings-icon green"><svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg></span><div><p>Scheduler</p><h2>Edit schedule</h2></div><button type="button" class="close-button ml-auto" @click="editingSchedule = null">×</button></div>
        <div class="schedule-edit-body">
          <div class="settings-form-grid mt-0"><label class="field-label">Name<input v-model="scheduleEditForm.name" required /></label><label class="field-label">Action<select v-model="scheduleEditForm.action"><option v-if="!schedulerActions.some(item => item[0] === scheduleEditForm.action)" :value="scheduleEditForm.action">Keep current: {{ editingSchedule.action || scheduleEditForm.action }}</option><option v-for="action in schedulerActions" :key="action[0]" :value="action[0]">{{ action[1] }}</option></select></label><label class="field-label wide">Schedule type<select v-model="scheduleEditForm.timeType"><option value="ONLYONCE">Once</option><option value="HOURLY">Every hour</option><option value="SPECIFICDAYS">Selected weekdays</option><option value="CHOOSEINTERVAL">Interval</option></select></label></div>
          <label v-if="scheduleEditForm.timeType === 'ONLYONCE'" class="field-label mt-4">Date and time<input v-model="scheduleEditForm.dateTime" type="datetime-local" required /></label>
          <label v-else-if="scheduleEditForm.timeType === 'HOURLY'" class="field-label mt-4">Minute of every hour<input v-model.number="scheduleEditForm.hourlyMinute" type="number" min="0" max="59" required /></label>
          <template v-else-if="scheduleEditForm.timeType === 'SPECIFICDAYS'"><label class="field-label mt-4">Time<input v-model="scheduleEditForm.time" type="time" required /></label><div class="weekday-picker"><button v-for="day in ['MONDAY','TUESDAY','WEDNESDAY','THURSDAY','FRIDAY','SATURDAY','SUNDAY']" :key="day" type="button" :class="{ active: scheduleEditForm.days.includes(day) }" @click="toggleScheduleDay(day)">{{ day.slice(0, 2) }}</button></div></template>
          <div v-else class="settings-form-grid mt-4"><label class="field-label">Interval hours<input v-model.number="scheduleEditForm.intervalHour" type="number" min="0" max="8760" /></label><label class="field-label">Interval minutes<input v-model.number="scheduleEditForm.intervalMinute" type="number" min="0" max="59" /></label></div>
        </div>
        <div class="modal-actions"><button type="button" class="secondary-button flex-1 sm:flex-none" @click="editingSchedule = null">Cancel</button><button class="primary-button flex-1 sm:flex-none">Save schedule</button></div>
      </form>
    </div>

    <div v-if="addOpen" class="fixed inset-0 z-50 grid items-end bg-slate-950/50 p-0 backdrop-blur-[2px] sm:place-items-center sm:p-5" @mousedown.self="addOpen = false">
      <form class="add-dialog w-full rounded-t-2xl bg-white shadow-2xl sm:max-w-2xl sm:rounded-2xl" @submit.prevent="addLinks">
        <div class="flex items-center justify-between border-b border-slate-200 px-4 py-4 sm:px-6"><div><p class="text-[10px] font-bold uppercase tracking-widest text-jd-blue">LinkGrabber</p><h2 class="text-xl font-bold text-slate-800">Add new links</h2></div><button type="button" class="close-button" aria-label="Close" @click="addOpen = false">×</button></div>
        <div class="max-h-[72dvh] space-y-4 overflow-y-auto p-4 sm:p-6"><label class="field-label">Links <span>one per line</span><textarea v-model="links" required autofocus placeholder="https://example.org/file.zip"></textarea></label><div class="grid gap-4 sm:grid-cols-2"><label class="field-label">Package name <span>optional</span><input v-model="packageName" placeholder="My downloads" /></label><label class="field-label">Download folder <span>optional</span><input v-model="destination" placeholder="/downloads/inbox" /></label></div><label class="flex cursor-pointer items-center justify-between rounded-xl border border-slate-200 bg-slate-50 p-4"><span><strong class="block text-sm text-slate-800">Start immediately</strong><small class="text-xs text-slate-500">Skip LinkGrabber and begin downloading</small></span><input v-model="autoStart" type="checkbox" class="toggle" /></label></div>
        <div class="flex gap-2 border-t border-slate-200 bg-slate-50 p-4 sm:justify-end sm:px-6"><button type="button" class="secondary-button flex-1 sm:flex-none" @click="addOpen = false">Cancel</button><button class="primary-button flex-1 sm:flex-none" :disabled="adding">{{ adding ? 'Adding…' : 'Add to JDownloader' }}</button></div>
      </form>
    </div>

    <div class="fixed right-3 top-17 z-[60] flex w-[min(360px,calc(100vw-24px))] flex-col gap-2 sm:right-5">
      <div v-for="toast in toasts" :key="toast.id" class="toast" :class="{ error: toast.error }"><i></i><span>{{ toast.text }}</span></div>
    </div>
  </div>
</template>
