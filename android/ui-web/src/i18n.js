// Wolfrium's language, set by WebSheet.java on <html lang>: English unless the player picked Spanish.
export const es = () => document.documentElement.lang === 'es';
export const t = (spanish, english) => (es() ? spanish : english);
