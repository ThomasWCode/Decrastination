// What the server's views hold (engine's views/ and sync/Protocol.kt): the words are the phone's, made there.

/** What a message, a sheet or a change is about. */
export interface About {
  taskId?: string | null;
  taskTitle?: string | null;
  eventKey?: string | null;
  eventTitle?: string | null;
  eventStart?: number | null;
  day?: string | null;
}

export interface TaskTile {
  id: string;
  title: string;
  minutes: string;
  due: string;
  overdue: boolean;
  source: string;
  line: string;
  tags: string[];
  /** Its start-by day: "Start by Thu", or "Start-by day was Tue". */
  startBy?: string | null;
  sameAs?: string | null;
  same?: Action | null;
  different?: Action | null;
}

export interface TaskGroup {
  title: string;
  tasks: TaskTile[];
}

export interface SourceLine {
  source: string;
  read: string;
  open: number;
  error?: string | null;
  note?: string | null;
}

export interface WorkView {
  sources: string[];
  byDue: TaskGroup[];
  bySubject: TaskGroup[];
  hidden: TaskTile[];
  finished: TaskTile[];
  read: SourceLine[];
  asOf?: number | null;
  canChange: boolean;
  form?: OwnTaskFormView | null;
  photoSide?: number | null;
  needs?: NeedsView | null;
}

/** A button the server gave: what it's called, and what it sends. */
export interface NeedButton {
  label: string;
  action: Action;
}

/** A conversation someone's waiting on you in. */
export interface NeedLine {
  key: string;
  what: string;
  subject: string;
  line: string;
  by?: string | null;
  quote: string;
  /** What the app knows that's worth knowing as you answer a chat. */
  know?: string | null;
  draft?: string | null;
  draftText: string;
  askDraft?: NeedButton | null;
  dismiss?: NeedButton | null;
  reopen?: NeedButton | null;
}

/** What's waiting on you in your mail and messages, and how the mail and the PC stand. */
export interface NeedsView {
  items: NeedLine[];
  putAway: NeedLine[];
  pc: string;
  gmail: string;
  school: string;
  chats?: string | null;
  readSchool?: Action | null;
  readSchoolLabel: string;
}

/** A photo read into tasks to check, or why not. */
export interface PhotoRead {
  tasks: OwnTaskEdit[];
  leftOut: string[];
  question?: string | null;
  why?: string | null;
}

export interface KindChoice {
  name: string;
  label: string;
  event: boolean;
}

/** What the form for a task of your own takes: the server's, as every rule is. */
export interface OwnTaskFormView {
  kinds: KindChoice[];
  maxTitle: number;
  maxClass: number;
  maxNotes: number;
  maxSteps: number;
  defaultMinutes: number;
  eventMinutes?: number;
  minMinutes?: number;
  maxMinutes?: number;
}

export interface DeviceLine {
  id: string;
  name: string;
  createdAt: number;
  lastSeenAt?: number | null;
  /** `phone`, or `worker` for the PC's. */
  kind: string;
}

export interface RevokedStop {
  job: string;
  worker: string;
  name: string;
  since: number;
  retry: boolean;
}

export interface PairingCode {
  code: string;
  expiresAt: number;
}

export interface SettingField {
  name: string;
  label: string;
  kind: string;
  value: unknown;
  min?: number | null;
  max?: number | null;
  codes: string[];
  maxLines?: number | null;
  maxLineLength?: number | null;
}

export interface SettingsPage {
  key: string;
  title: string;
  says: string;
  fields: SettingField[];
  note?: string | null;
}

export interface ListLine {
  line: string;
  delete?: Action | null;
}

export interface CredentialField {
  name: string;
  label: string;
  secret: boolean;
  held: boolean;
}

export interface CredentialGroup {
  title: string;
  fields: CredentialField[];
}

/** The storage, as Settings shows it (6.10.0): each free allowance's line, the box's own, when it was read, and what couldn't be. */
export interface StorageView {
  lines: StorageLine[];
  box: string[];
  read: string;
  problems: string[];
}

/** What's asking Claude now (D-189): what, and since when. */
export interface Running {
  words: string;
  since: number;
}

/** The switches (D-189), as the server has them; [ask]: the change wasn't made, as something's running, and your word on it is asked. */
export interface SwitchesView {
  problem?: string | null;
  claude: boolean;
  asleep: boolean;
  r2: boolean;
  r2Status?: string | null;
  running: Running[];
  finishing: boolean;
  ask: boolean;
}

/** A change to the switches: each given, set; one that stops Claude while something's running, with your word on it. */
export interface SwitchesChange {
  restore?: RestoreControls;
  claude?: boolean;
  asleep?: boolean;
  r2?: boolean;
  running?: "cut" | "finish";
}

export interface StorageLine {
  label: string;
  used: string;
  percent: number;
  passes?: string | null;
  near: boolean;
}

export interface SettingsView {
  pages: SettingsPage[];
  school: ListLine[];
  rules: ListLine[];
  facts: ListLine[];
  factsRoom?: string | null;
  maxRule?: number;
  credentials: CredentialGroup[];
  canChange: boolean;
  efforts: string[];
  effortNote: string;
  calls: CallLine[];
  phoneOnly: string[];
  push?: PushView | null;
  /** The storage and its allowances, as the server last read them (6.10.0). */
  storage?: StorageView | null;
}

export interface PushChannel {
  key: string;
  label: string;
}

export interface PushView {
  key: string;
  channels: PushChannel[];
}

export interface CallLine {
  at: number;
  line: string;
  details: string;
}

export interface ResetChoice {
  title: string;
  takes: string;
  button: ChatButton;
}

export interface SpendingControls {
  claude: boolean;
  capUsd: number | null;
}

export interface RestoreControls {
  current: SpendingControls;
  saved: SpendingControls;
}

export interface ImportResult {
  said: string;
  controls?: RestoreControls | null;
}

export interface BackupView {
  resetNote?: string;
  assessmentFailed?: boolean;
  backUp: string;
  restore: string;
  fit?: string | null;
  canDownload: boolean;
  lastNightly?: string | null;
  copies: string[];
  resets: ResetChoice[];
  tooBig: string;
  canChange: boolean;
}

export interface SetupLine {
  title: string;
  done?: boolean | null;
  detail: string;
  /** What the row asks, each its button's words and what it sends. */
  answers?: { label: string; action: Action }[];
}

export interface SetupView {
  saved: SetupLine[];
  sources: SetupLine[];
  claude: SetupLine;
}

/** A command's action, as the server makes it or as a form fills it in: `type` says which. */
export type Action = { type: string } & Record<string, unknown>;

/** What came of a command. */
export interface Outcome {
  id: string;
  state: "applied" | "dropped" | "refused";
  why?: string | null;
  revision: number;
  /** What takes it back, where only its owner could say. */
  undo?: Action | null;
  undoForMs?: number | null;
  /** What's said of it, where its owner's words are the answer. */
  said?: string | null;
}

/** What's asked of a task where it takes the server's rules to make the commands (engine's views/TaskAsks.kt). */
export interface TaskAsk {
  kind: string;
  at?: number | null;
  minutes?: number | null;
  date?: string | null;
  step?: number | null;
  expected?: string | null;
  stepKey?: string | null;
}

/** What came of a [TaskAsk]. */
export interface Asked {
  done: boolean;
  said?: string | null;
}

export interface TaskAction {
  label: string;
  action?: Action | null;
  ask?: TaskAsk | null;
  confirm?: string | null;
  detail?: string | null;
  undo?: Action | null;
  /** The page it goes to once it's gone through. */
  then?: string | null;
}

export interface TaskField {
  kind: string;
  label: string;
  says: string;
  note?: string | null;
  changes: boolean;
  undo?: TaskAction | null;
}

export interface StepLine {
  line: string;
  done: boolean;
  tick?: Action | null;
  timer?: TaskAction | null;
}

export interface NoteLine {
  line: string;
  delete?: TaskAction | null;
}

export interface OwnStep {
  title: string;
  minutes: number;
  from?: number | null;
  dueAt?: number | null;
  where?: string | null;
  id?: string;
  anyOrder?: boolean;
}

export interface OwnTask {
  title: string;
  notes: string;
  kind: string;
  className?: string | null;
  dueAt?: number | null;
  startFrom?: number | null;
  minutes: number;
  steps: OwnStep[];
  where: string;
}

export interface OwnTaskEdit {
  sourceId: string;
  task: OwnTask;
  base?: string | null;
}

export interface TaskView {
  id: string;
  title: string;
  detail: string;
  line: string;
  minutes: string;
  due: string;
  overdue: boolean;
  own: boolean;
  tags: string[];
  fields: TaskField[];
  steps: StepLine[];
  instructions: string[];
  notes: NoteLine[];
  actions: TaskAction[];
  notable: boolean;
  maxNote?: number;
  edit?: OwnTaskEdit | null;
  where?: string | null;
}

export interface ChatQuote {
  id: string;
  who: string;
  line: string;
}

export interface ChatChip {
  words: string;
  send: Action;
}

export interface ChatSourceLine {
  title: string;
  url?: string | null;
}

export interface ChatDid {
  line: string;
  undone: boolean;
  undo?: Action | null;
  /** Said outside the fold (6.10.1): red where it didn't pass. */
  problem?: boolean;
}

export interface ChatButton {
  label: string;
  action?: Action | null;
  edit?: OwnTaskEdit | null;
  primary: boolean;
  confirm?: string | null;
  detail?: string | null;
  yes?: string | null;
  no?: string | null;
}

export interface ChatCard {
  id: string;
  heading: string;
  title?: string | null;
  line?: string | null;
  steps: string[];
  notes?: string | null;
  lines: string[];
  note?: string | null;
  open?: string | null;
  state?: string | null;
  aside: boolean;
  buttons: ChatButton[];
}

/** A photo of yours in the chat (6.8.0): where it's fetched from while its file's on the server, and Felix's line of it. */
export interface ChatPhotoView {
  url?: string | null;
  note: string;
}

export interface ChatRow {
  id: string;
  yours: boolean;
  at: number;
  time: string;
  day?: string | null;
  texts: string[];
  about?: string | null;
  quote?: ChatQuote | null;
  archived: boolean;
  waiting: boolean;
  mark?: Action | null;
  note?: string | null;
  takeBack?: Action | null;
  tryAgain: boolean;
  chips: ChatChip[];
  ratable: boolean;
  rating: string;
  feedback: string;
  preferred: string;
  unsent: string[];
  did: string;
  wrong: string;
  folds: boolean;
  problem: boolean;
  searched?: string | null;
  sources: ChatSourceLine[];
  shown: ChatCard[];
  cards: ChatCard[];
  lines: ChatDid[];
  said?: string | null;
  /** Yours, its photos (6.8.0). */
  photos?: ChatPhotoView[];
  /** Its files on the box (D-191): yours sent with it, his from your PC or an email. */
  files?: ChatFileView[];
  /** What a job on your PC asks of you (D-190). */
  ask?: ChatAskView | null;
  /** What a job on your PC did (D-190), a line a step, folded with the rest. */
  steps?: string[];
}

/** A file on the box in the chat (D-191): its name and size, and where it's downloaded from, none once it's gone from Files. */
export interface ChatFileView {
  id: string;
  name: string;
  size: string;
  url?: string | null;
}

/**
 * What a job on your PC asks (D-190): [what] in full, a command or a path; [keys] where it would read your keys; Allow and Deny to
 * send while it's [waiting], till [until]; and how it was answered ([state]) after.
 */
export interface ChatAskView {
  heading: string;
  what: string;
  keys: boolean;
  waiting: boolean;
  state?: string | null;
  allow?: Action | null;
  deny?: Action | null;
  until: number;
  /** Its buttons' words: Allow and Deny, or for a job asked before today, Run it and Drop it. */
  yes: string;
  no: string;
}

/** A file as Files names it (D-191), its size in bytes: what a message sends of one put there ahead of it. */
export interface ChatFile {
  id: string;
  name: string;
  size: number;
  type: string;
}

/** One file in Files (D-191): its size said and in bytes, where it came from, when it came and when it goes, and where it's downloaded from. */
export interface FileRow {
  id: string;
  name: string;
  size: string;
  bytes: number;
  type: string;
  from: string;
  came: string;
  goes: string;
  url: string;
}

/** Files on the box (D-191), the newest first, with how much is kept of what's allowed and what's to know of them. */
export interface FilesView {
  files: FileRow[];
  used: string;
  about: string;
}

export interface ChangeRow {
  id: string;
  about: string;
  words: string;
  says?: string | null;
  reading: boolean;
  problem: boolean;
  heading?: string | null;
  lines: string[];
  note?: string | null;
  rewrite: boolean;
  buttons: ChatButton[];
}

export interface ChatView {
  name: string;
  rows: ChatRow[];
  earlier: number;
  page: number;
  more: boolean;
  firstUnread?: string | null;
  unread: number;
  newestAt?: number | null;
  typing: boolean;
  sentAt?: number | null;
  cancel?: Action | null;
  claudeOff?: string | null;
  intro?: string | null;
  examples: string[];
  chips: ChatChip[];
  offer?: ChatQuote | null;
  quiet?: string | null;
  markAll?: Action | null;
  clear?: ChatButton | null;
  toCheck: ChangeRow[];
  inUse: ChangeRow[];
  canChange: boolean;
  form?: OwnTaskFormView | null;
  maxText: number;
  maxRewrite?: number;
  /** How many photos a message takes, and the side each is shrunk to (6.8.0). */
  maxPhotos: number;
  photoSide: number;
  maxFeedback: number;
  readAfterMs: number;
  undoMs: number;
  cancelAfterMs: number;
}

export interface NoticesView {
  unread: number;
  setup: boolean;
  /** The storage nearest a free allowance's end, where one's past 80% (6.10.0). */
  storage?: string | null;
  /** Claude's spend today, where it looks wrong. */
  spend?: string | null;
}

export interface PeriodChoice {
  key: string;
  label: string;
  chosen: boolean;
}

export interface DayBar {
  label: string;
  today: boolean;
  share: number;
  line: string;
  quiet: boolean;
}

export interface StatsView {
  periods: PeriodChoice[];
  heading: string;
  tiles: { label: string; value: string; note: string; warn: boolean }[];
  days: DayBar[];
  foldAfter: number;
  subjects: string[];
  /** Each subject's focus sessions, and what's said with none. */
  sessions?: string[];
  noSessions?: string | null;
  /** Felix's messages by why he wrote. */
  felix?: string[];
  learned: { line: string; forget?: ChatButton | null }[];
  nothingLearned?: string | null;
  inFull: string[];
  canChange: boolean;
}

export interface WeekView {
  week: string;
  done: boolean;
  doneWords: string;
  feel: string;
  feelNote: string;
  questions: { name: string; label: string }[];
  save: string;
  latest?: { heading: string; lines: string[] } | null;
  canChange: boolean;
}

export interface ReviewLine {
  text: string;
  undo?: Action | null;
}

export interface ReviewCard {
  id: number;
  week: string;
  lines: string[];
  tidy?: ReviewLine | null;
  checkIn?: string | null;
}

export interface ReviewsView {
  cards: ReviewCard[];
  none?: string | null;
}
