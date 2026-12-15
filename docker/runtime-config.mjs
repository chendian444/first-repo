export const runtimeRoles = () => {
  const role = process.env.WHEEL_ROLE || 'all'
  if (!['all', 'sender', 'receiver'].includes(role)) throw Error('WHEEL_ROLE must be all, sender or receiver')
  return role === 'all' ? ['receiver', 'sender'] : [role]
}
export const rolePorts = role => role === 'receiver'
  ? { ui: 18090, api: 18092, receive: 19031, input: 0 }
  : { ui: 18080, api: 18082, receive: 19021, input: 19020 }
