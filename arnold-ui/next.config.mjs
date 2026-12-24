/** @type {import('next').NextConfig} */
const nextConfig = {
  // Extra hostnames allowed to load dev-server assets, e.g. ARNOLD_DEV_ORIGINS=arnold.local (comma separated).
  allowedDevOrigins: (process.env.ARNOLD_DEV_ORIGINS || '')
    .split(',')
    .map((origin) => origin.trim())
    .filter(Boolean),
};

export default nextConfig;
