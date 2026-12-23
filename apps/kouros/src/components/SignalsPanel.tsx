import { useState } from 'react';
import { SettingsSection, Switch, TButton } from '@jkos/ui';
import { downloadMyData, eraseSignals, setRecording, useSignalSettings } from '../signals';
import './signals.css';

/** What is recorded, in one sentence: the notice and the settings say the same thing. */
const WHAT = 'KourOS records what you skip, finish, pick and search for, and when something breaks. It uses this for your mixes and stations.';
const WHO = 'Only you can see it. The admin sees totals over three or more people, never who.';

/** The settings drawer's section: the switch, the download, the delete. */
export function SignalsSettings() {
  const s = useSignalSettings();
  const [asking, setAsking] = useState(false);
  const [said, setSaid] = useState('');
  if (!s) return null;
  const attempt = (work: () => Promise<string>) => () => { work().then(setSaid, () => setSaid('That did not work. Try again.')); };

  return (
    <SettingsSection label="Listening signals">
      <div className="kr-signals-row">
        <span>Record how I listen</span>
        <Switch checked={s.recording} aria-label="Record how I listen"
          onChange={(on: boolean) => attempt(async () => { await setRecording(on); return on ? 'Recording.' : 'Off. Nothing new is recorded.'; })()} />
      </div>
      <p className="kr-signals-text">{WHAT} {WHO} Details are deleted after {s.kept_months} months.</p>
      <div className="kr-signals-row">
        <TButton onClick={attempt(async () => { await downloadMyData(); return 'Downloaded.'; })}>Download my data</TButton>
        {asking ? (
          <TButton onClick={attempt(async () => { setAsking(false); return `Deleted ${await eraseSignals()} signals.`; })}>Delete for good?</TButton>
        ) : (
          <TButton quiet onClick={() => setAsking(true)}>Delete signals</TButton>
        )}
      </div>
      <p className="kr-signals-text" role="status">{said || 'Deleting keeps your play history, playlists and ratings.'}</p>
    </SettingsSection>
  );
}

/** Shown until answered, once per person: the server remembers, so not once per device. */
export function SignalsNotice() {
  const s = useSignalSettings();
  if (!s || s.noticed_at) return null;
  const answer = (on: boolean) => { setRecording(on).catch(() => { /* asked again next time */ }); };
  return (
    <aside className="kr-signals-notice" aria-label="What KourOS records">
      <p className="kr-signals-text">{WHAT} {WHO} You can change this, or delete it, in Settings.</p>
      <div className="kr-signals-row">
        <TButton onClick={() => answer(true)}>OK</TButton>
        <TButton quiet onClick={() => answer(false)}>Turn it off</TButton>
      </div>
    </aside>
  );
}
