import { useRef, useState } from 'react';

interface ConfirmDeleteButtonProps {
  label?: string;
  confirmLabel?: string;
  itemName: string;
  disabled?: boolean;
  isDeleting?: boolean;
  onConfirm: () => Promise<void> | void;
}

export function ConfirmDeleteButton({
  label = 'Delete',
  confirmLabel = 'Confirm delete',
  itemName,
  disabled = false,
  isDeleting = false,
  onConfirm,
}: ConfirmDeleteButtonProps) {
  const [confirming, setConfirming] = useState(false);
  const triggerRef = useRef<HTMLButtonElement | null>(null);

  if (confirming) {
    return (
      <div
        className="inline-actions"
        role="group"
        aria-label={`Confirm deleting ${itemName}`}
        onKeyDown={(event) => {
          if (event.key === 'Escape' && !isDeleting) {
            event.stopPropagation();
            setConfirming(false);
            queueMicrotask(() => triggerRef.current?.focus());
          }
        }}
      >
        <button
          type="button"
          className="btn-danger btn-sm"
          disabled={disabled || isDeleting}
          onClick={async () => {
            try {
              await onConfirm();
            } finally {
              setConfirming(false);
            }
          }}
        >
          {isDeleting ? 'Deleting...' : confirmLabel}
        </button>
        <button
          type="button"
          className="btn-secondary btn-sm"
          disabled={isDeleting}
          onClick={() => {
            setConfirming(false);
            queueMicrotask(() => triggerRef.current?.focus());
          }}
        >
          Cancel
        </button>
      </div>
    );
  }

  return (
    <button
      ref={triggerRef}
      type="button"
      className="btn-danger-outline btn-sm"
      disabled={disabled || isDeleting}
      aria-label={`${label} ${itemName}`}
      onClick={() => setConfirming(true)}
    >
      {label}
    </button>
  );
}
