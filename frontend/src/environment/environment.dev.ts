// Dynamic API URL: uses same host as frontend but port 8080
const apiHost = typeof window !== 'undefined' ? window.location.hostname : 'localhost';
export const environment = {
  // apiUrl: 'https://api.rpg-play-ai.com',
  apiUrl: `http://${apiHost}:8080`,
  production: false,
};
