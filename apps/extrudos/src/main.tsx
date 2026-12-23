import { createRoot } from 'react-dom/client'
import '@jkos/ui/tokens.css'
import './app.css'
import './web.css'
import './http'
import App from './App'

createRoot(document.getElementById('root')!).render(<App />)
