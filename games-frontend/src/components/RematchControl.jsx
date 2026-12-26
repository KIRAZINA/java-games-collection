import { useState } from 'react';
import { roomsApi } from '../api/api.js';

export function RematchControl({ roomId, playerId }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  async function handleRematch() {
    if (busy || !roomId || !playerId) return;
    setBusy(true);
    setError('');
    try {
      await roomsApi.rematch(roomId, playerId);
    } catch (err) {
      if (err?.status === 403) {
        setError(err.message || 'Not authorized to request a rematch. Please rejoin the room.');
      } else if (err?.status === 409) {
        setError(err.message || 'Rematch is only available after the game ends.');
      } else {
        setError(err?.message || 'Unable to start rematch.');
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="rematch-controls">
      <button
        type="button"
        className="btn-primary rematch-button"
        onClick={handleRematch}
        disabled={busy}
      >
        {busy ? 'Starting rematch…' : 'Play Again / Rematch'}
      </button>
      {error && <p className="error-line" role="alert">{error}</p>}
    </div>
  );
}

export default RematchControl;
