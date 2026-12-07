import type { ErrorCode } from '@paraquiz/shared'

export type ClientErrorCode = ErrorCode | 'NETWORK'

const MESSAGES: Record<ClientErrorCode, string> = {
  INVALID_PAYLOAD: 'Некоректні дані. Перевір поля й спробуй ще раз.',
  QUIZ_NOT_FOUND: 'Квіз не знайдено.',
  ROOM_NOT_FOUND: 'Гру з таким PIN не знайдено.',
  ROOM_FULL: 'У грі вже немає вільних місць.',
  GAME_ALREADY_STARTED: 'Гра вже почалася — приєднатися не можна.',
  NICKNAME_TAKEN: 'Цей нікнейм уже зайнятий. Обери інший.',
  NOT_AUTHORIZED: 'Немає доступу до цієї гри.',
  INVALID_STATE: 'Ця дія зараз недоступна.',
  NO_PLAYERS: 'Потрібен хоча б один гравець, щоб почати.',
  ALREADY_ANSWERED: 'Ти вже відповів на це питання.',
  TOO_LATE: 'Час вийшов — відповідь не зараховано.',
  WRONG_QUESTION: 'Це питання вже закрите.',
  KICKED: 'Ведучий видалив тебе з гри.',
  RATE_LIMITED: 'Забагато запитів. Зачекай кілька секунд і спробуй ще раз.',
  ROOM_BUSY: 'Сервер зараз зайнятий. Спробуй ще раз за мить.',
  INTERNAL: 'Сталася помилка на сервері. Спробуй ще раз.',
  NETWORK: 'Немає зв’язку із сервером. Спробуй ще раз.',
}

export function errorMessage(code: ClientErrorCode): string {
  return MESSAGES[code]
}

export const REMOVED_MESSAGES: Record<'KICKED' | 'ROOM_CLOSED', string> = {
  KICKED: 'Ведучий видалив тебе з гри.',
  ROOM_CLOSED: 'Гру завершено ведучим.',
}
