// DEV 루프백의 공개 리소스와 기존 상세 화면만 연결한다.
const spring = 'http://127.0.0.1:8181';

export default {
  poweredByHeader: false,
  async rewrites() {
    return ['css', 'js', 'images', 'fonts', 'uploads/destinations', 'thumbnails/destinations'].map(prefix => ({
      source: `/${prefix}/:file+`,
      destination: `${spring}/${prefix}/:file+`,
    }));
  },
  async redirects() {
    return [{ source: '/destinations/:path*', destination: `${spring}/destinations/:path*`, permanent: false }];
  },
  async headers() {
    return [{ source: '/:path*', headers: [{ key: 'X-Robots-Tag', value: 'noindex, nofollow' }] }];
  },
};
