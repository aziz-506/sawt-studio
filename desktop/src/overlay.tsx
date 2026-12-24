import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import OverlayPill from './OverlayPill'
import './index.css'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <OverlayPill />
  </StrictMode>,
)
