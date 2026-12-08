export default function FileTransferProgress({ label, percent }: { label: string; percent: number | null }) {
  return (
    <span style={{ display: 'inline-flex', alignItems: 'center', maxWidth: '100%', gap: 8 }}>
      <progress aria-label={label} max={100} value={percent ?? undefined} style={{ inlineSize: 'min(8rem, 40vw)' }} />
      <span>{percent === null ? label : `${percent}%`}</span>
    </span>
  )
}
