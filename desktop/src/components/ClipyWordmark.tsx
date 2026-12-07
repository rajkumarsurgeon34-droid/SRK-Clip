/** The canonical Clipy mark + wordmark, kept byte-for-byte in step with the
 *  web app's `components/brand/ClipyMark.tsx` / `ClipyWordmark.tsx`. The
 *  desktop app is a separate Vite bundle so it cannot import them; if the
 *  brand changes, change it in both places. */

interface MarkProps {
  size?: number;
  className?: string;
}

export function ClipyMark({ size = 40, className }: MarkProps) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 64 64"
      fill="none"
      className={className}
      aria-label="SRK Clip"
    >
      <defs>
        <linearGradient
          id="clipyMarkGrad"
          x1="20"
          y1="18"
          x2="45"
          y2="49"
          gradientUnits="userSpaceOnUse"
        >
          <stop offset="0" stopColor="#FF6A3D" />
          <stop offset="0.55" stopColor="#FF4D29" />
          <stop offset="1" stopColor="#FF2778" />
        </linearGradient>
      </defs>
      <rect x="2" y="2" width="60" height="60" rx="14" fill="#14172E" />
      <path d="M12 20 V12 H20 M44 12 H52 V20 M52 44 V52 H44 M20 52 H12 V44" stroke="#FFFFFF" strokeWidth="4" strokeLinecap="round" strokeLinejoin="round" />
      <circle cx="32" cy="32" r="10" fill="url(#clipyMarkGrad)" />
    </svg>
  );
}

interface WordmarkProps {
  size?: number;
  className?: string;
  showMark?: boolean;
}

export function ClipyWordmark({ size = 40, className = "", showMark = true }: WordmarkProps) {
  return (
    <span
      className={`inline-flex items-center ${className}`}
      style={{ gap: Math.round(size * 0.08) }}
    >
      {showMark && <ClipyMark size={size} />}
      <span
        className="font-extrabold text-current"
        style={{
          fontSize: Math.round(size * 0.82),
          lineHeight: 1,
          letterSpacing: "-0.045em",
        }}
      >
        <span className="text-flash-500">SRK</span>{"\u00a0"}Clip
      </span>
    </span>
  );
}
