// Sample screens for the PC preview (the same shapes Java sends).
// The game picture stands in for what Java sends (WebSheet.image: the game's cover or icon); a small copy of
// Wolfrium's icon, inlined into the page (~5 KB).
import wolfIcon from './preview-assets/wolficon-80.png';
export const SAMPLES = {
  'Ordenar': {
    type: 'dropdown', title: 'Ordenar por', value: 'played', anchor: { top: 290, bottom: 338, left: 314, right: 16 },
    options: [ { id: 'played', label: 'Jugados recientemente' }, { id: 'added', label: 'Añadidos recientemente' }, { id: 'name', label: 'Nombre (A–Z)' } ],
  },
  'Juego': {
    type: 'menu', columns: false, image: wolfIcon, title: 'Netorare Imouto Misaki',
    sections: [
      { title: 'Elige el motor gráfico', items: [
        { id: 'native', icon: 'play', label: 'Wolfrium', detail: 'Nativo · Tus partidas' },
        { id: 'retrom', icon: 'fast', label: 'Retrom', detail: 'Web · Más lento, sin partidas' } ] },
      { items: [ { id: 'reimport', icon: 'refresh', label: 'Reimportar' }, { id: 'cover', icon: 'photo', label: 'Cambiar foto' } ] },
    ],
  },
  'Acerca de': {
    type: 'notice', tone: 'info', wave: true, logo: true, image: wolfIcon, title: 'Acerca de Wolfrium', dismissible: false,
    message: 'Motor nativo de Android para juegos de WOLF RPG Editor. Versión 0.3.0 (preliminar).\n\nCréditos:\n• UberWolf © 2023 Sinflower, MIT\n• Archivador de DX Library © Takumi Yamada\n• Retrom wolf-web 0.1.0, MPL 2.0, sin cambios (github.com/retrom-project/wolf-web)\n• Iconos Streamline Flex, CC BY 4.0\n\nSin relación con SmokingWOLF, autor de WOLF RPG Editor.',
    buttons: [{ id: 'ok', label: 'Aceptar', style: 'primary' }],
  },
  'Ayuda': {
    type: 'notice', tone: 'info', wave: true, logo: true, image: wolfIcon, title: 'Ayuda', dismissible: false,
    message: 'Wolfrium está en desarrollo. Si un juego falla, cuéntanos cuál y qué pasó: cada informe mejora la compatibilidad.',
    buttons: [{ id: 'ok', label: 'Aceptar', style: 'primary' }],
  },
  'Opciones': {
    type: 'drawer', image: wolfIcon, title: 'Opciones', subtitle: 'President Yukino', version: 'WOLF 2.22',
    sections: [
      { title: 'Partida', items: [
        { id: 'speed', kind: 'choice', icon: 'fast', label: 'Velocidad', detail: 'Acelera textos, animaciones y combates', value: '1', options: [{ id: '1', label: '1×' }, { id: '2', label: '2×' }, { id: '4', label: '4×' }] },
        { id: 'screenshot', icon: 'camera', label: 'Captura de pantalla', detail: 'Se guarda en Imágenes › Wolfrium' },
        { id: 'title', icon: 'home', label: 'Volver al título', style: 'danger' },
      ] },
      { title: 'Pantalla', items: [
        { id: 'scale', kind: 'choice', icon: 'screen', label: 'Escala', value: 'fit', options: [{ id: 'fit', label: 'Ajustar' }, { id: 'integer', label: 'Píxel exacto' }, { id: 'stretch', label: 'Estirar' }] },
        { id: 'filter', kind: 'choice', icon: 'sparkle', label: 'Filtro', value: 'sharp', options: [{ id: 'sharp', label: 'Nítido' }, { id: 'smooth', label: 'Suavizado' }] },
      ] },
      { title: 'Controles', items: [
        { id: 'style', kind: 'choice', icon: 'palette', label: 'Estilo', value: 'lemuroid', options: [{ id: 'lemuroid', label: 'Lemuroid' }, { id: 'mando', label: 'Mando' }] },
        { id: 'opacity', kind: 'choice', icon: 'opacity', label: 'Opacidad', value: '75', options: ['25', '50', '75', '100'].map(v => ({ id: v, label: v + ' %' })) },
        { id: 'vibrate', kind: 'toggle', icon: 'vibrate', label: 'Vibración', detail: 'Al pulsar los botones', value: true },
        { id: 'edit', icon: 'gamepad', label: 'Editar controles', detail: 'Mover y cambiar el tamaño de los botones' },
      ] },
      { title: 'Herramientas', items: [
        { id: 'cheats', icon: 'sparkle', label: 'Trucos', detail: 'Partida actual y archivos guardados' },
        { id: 'map', icon: 'map', label: 'Explorar mapa' },
        { id: 'issues', icon: 'shield', label: 'Estado de compatibilidad', count: 3 },
      ] },
    ],
  },
  'Evento detenido': {
    type: 'notice', tone: 'error', title: 'Evento detenido', dismissible: false,
    message: 'Wolfrium no pudo ejecutar esta instrucción. Si omites el evento, podrías perder parte de la escena o impedir que avance la partida.',
    trace: 'Común 219 プレイヤーの選択 · línea 388\n  llamado desde Común 234 ゲームコモン · línea 12\n  llamado desde Común 261 オープニングコモン · línea 330\n  llamado desde TitleMap.mps / タイトル用イベント (0) · línea 48 · comando 402\nComando pendiente',
    buttons: [{ id: 'title', label: 'Volver al título', style: 'ghost' }, { id: 'skip', label: 'Continuar sin este evento', style: 'primary' }],
  },
  'Escribir': { type: 'input', title: 'Escribe tu nombre', value: 'Yukino', maxLength: 8, cancelable: true },
  'Mapas': {
    type: 'list', icon: 'map', title: 'Explorar mapa', subtitle: '56 mapas', search: true, searchHint: 'Buscar por nombre o número',
    items: Array.from({ length: 56 }, (_, i) => ({ id: String(i), num: i, label: ['TitleMap.mps', '生徒会室.mps', '校門.mps', 'Street_day.mps', '自室.mps', 'カフェ.mps'][i % 6] })),
  },
  'Compatibilidad': {
    type: 'notice', tone: 'warning', title: 'Estado de compatibilidad', message: '3 avisos en esta partida. No impiden jugar.',
    trace: 'Aproximado: comando 140 · Punto de bucle de audio pendiente (1)\nAproximado: comando 290 · Efecto de personaje 8 pendiente (2)\nAudio no disponible: BGM/old.mid (1)', traceOpen: true, traceLabel: 'Avisos',
    buttons: [{ id: 'ok', label: 'Cerrar', style: 'primary' }],
  },
  'Importando': { type: 'progress', title: 'Importando juego', message: 'Convirtiendo mapas… 23 / 56' },
  'Importar': {
    type: 'progress', image: 'wolf', name: 'Netorare Imouto Misaki', okLabel: 'Aceptar', title: 'Importando', message: 'Convirtiendo los datos del juego…', dismissible: false,
  },
};
