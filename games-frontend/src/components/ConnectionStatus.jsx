/**
 * Subtle live-connection indicator shown only while the room socket is not
 * connected. Uses a plain span (not role=status) so it never competes with
 * game status/winner announcements.
 */
export function ConnectionStatus({ status }) {
  if (!status || status === 'connected') return null;
  const label = status === 'connecting' ? 'Connecting…' : 'Reconnecting…';
  return (
    <span
      className="ws-connection-status"
      data-ws-status={status}
      aria-live="polite"
      title="Live room connection"
    >
      {label}
    </span>
  );
}
