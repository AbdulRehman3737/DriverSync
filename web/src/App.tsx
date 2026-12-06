import { useCallback, useState } from 'react'
import { auth } from './api'
import Login from './Login'
import Live from './Live'

export default function App() {
  const [token, setToken] = useState(auth.token)
  const signOut = useCallback(() => {
    auth.set(null)
    setToken(null)
  }, [])
  if (!token) {
    return (
      <Login
        onLogin={(t) => {
          auth.set(t)
          setToken(t)
        }}
      />
    )
  }
  return <Live onSignOut={signOut} />
}
