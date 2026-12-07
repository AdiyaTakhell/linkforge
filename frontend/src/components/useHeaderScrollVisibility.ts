import { useEffect, useRef, useState } from 'react';

/**
 * Tracks vertical scroll direction so sticky headers hide on scroll down
 * and reveal immediately on scroll up or near the top of the page.
 */
export function useHeaderScrollVisibility(thresholdPx = 48): boolean {
  const [isHidden, setIsHidden] = useState(false);
  const lastScrollYRef = useRef(0);

  useEffect(() => {
    if (typeof window === 'undefined') {
      return;
    }

    lastScrollYRef.current = window.scrollY;

    const handleScroll = () => {
      const currentY = window.scrollY;
      const previousY = lastScrollYRef.current;

      if (currentY <= thresholdPx) {
        setIsHidden(false);
      } else if (currentY > previousY + 6) {
        setIsHidden(true);
      } else if (currentY < previousY - 6) {
        setIsHidden(false);
      }

      lastScrollYRef.current = currentY;
    };

    window.addEventListener('scroll', handleScroll, { passive: true });
    return () => window.removeEventListener('scroll', handleScroll);
  }, [thresholdPx]);

  return isHidden;
}
