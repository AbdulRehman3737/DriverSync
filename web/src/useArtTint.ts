import { useEffect, useState } from 'react'

const FALLBACK = '201 169 110' // brass

/**
 * Picks a soft accent colour from the album art (average of its more colourful pixels),
 * returned as "r g b" for use in CSS: rgb(var(--tint) / 0.4).
 */
export function useArtTint(src: string | null | undefined): string {
  const [tint, setTint] = useState(FALLBACK)

  useEffect(() => {
    if (!src) {
      setTint(FALLBACK)
      return
    }
    let cancelled = false
    const img = new Image()
    img.onload = () => {
      if (cancelled) return
      const size = 24
      const canvas = document.createElement('canvas')
      canvas.width = canvas.height = size
      const ctx = canvas.getContext('2d', { willReadFrequently: true })
      if (!ctx) return
      ctx.drawImage(img, 0, 0, size, size)
      const { data } = ctx.getImageData(0, 0, size, size)
      let r = 0, g = 0, b = 0, weight = 0
      for (let i = 0; i < data.length; i += 4) {
        const [pr, pg, pb] = [data[i], data[i + 1], data[i + 2]]
        const max = Math.max(pr, pg, pb)
        const min = Math.min(pr, pg, pb)
        const w = (max - min) / 255 + 0.05 // favour saturated pixels
        if (max < 25) continue // skip near-black
        r += pr * w
        g += pg * w
        b += pb * w
        weight += w
      }
      if (weight === 0) return setTint(FALLBACK)
      // lift very dark tints so they still glow on the dark background
      const lift = (v: number) => Math.round(Math.min(255, 60 + (v / weight) * 0.85))
      setTint(`${lift(r)} ${lift(g)} ${lift(b)}`)
    }
    img.src = src
    return () => {
      cancelled = true
    }
  }, [src])

  return tint
}
