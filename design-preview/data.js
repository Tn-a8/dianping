/* 预览版共用：图标库 + 模拟数据（取自 hmdp.sql 真实数据，后端未启动也能看） */
const STROKE = 'fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"';
const P = {
  search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/>',
  right: '<path d="m9 6 6 6-6 6"/>',
  left: '<path d="m15 6-6 6 6 6"/>',
  down: '<path d="m6 9 6 6 6-6"/>',
  up: '<path d="m6 15 6-6 6 6"/>',
  heart: '<path d="M19.5 12.6 12 20l-7.5-7.4a5.1 5.1 0 0 1 7.2-7.2l.3.3.3-.3a5.1 5.1 0 0 1 7.2 7.2z"/>',
  comment: '<path d="M21 12a8 8 0 0 1-8 8H8l-5 3V12a8 8 0 0 1 8-8h2a8 8 0 0 1 8 8z"/>',
  user: '<circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/>',
  home: '<path d="m3 11 9-8 9 8v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"/>',
  map: '<path d="M9 4 3 6v14l6-2 6 2 6-2V4l-6 2-6-2z"/><path d="M9 4v14M15 6v14"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  star: '<path d="m12 3 2.8 5.9 6.4.8-4.7 4.4 1.2 6.4L12 17.5 6.3 20.5l1.2-6.4L2.8 9.7l6.4-.8z"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
  pin: '<path d="M12 21s-7-5.3-7-11a7 7 0 0 1 14 0c0 5.7-7 11-7 11z"/><circle cx="12" cy="10" r="2.5"/>',
  share: '<path d="M12 3v12M8 7l4-4 4 4M5 12v7a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-7"/>',
  more: '<circle cx="5" cy="12" r="1.2"/><circle cx="12" cy="12" r="1.2"/><circle cx="19" cy="12" r="1.2"/>',
  food: '<path d="M3 2v7c0 1.1.9 2 2 2h4a2 2 0 0 0 2-2V2M7 2v20M21 15V2a5 5 0 0 0-5 5v6c0 1.1.9 2 2 2h3zM21 15v7"/>',
  music: '<path d="M9 18V5l12-2v13"/><circle cx="6" cy="18" r="3"/><circle cx="18" cy="16" r="3"/>',
  scissors: '<circle cx="6" cy="6" r="3"/><circle cx="6" cy="18" r="3"/><path d="M20 4 8.12 15.88M14.47 14.48 20 20M8.12 8.12 12 12"/>',
  dumbbell: '<path d="m14.4 14.4-4.8-4.8M18.657 21.485a2 2 0 1 1-2.829-2.828l-1.767 1.768a2 2 0 1 1-2.829-2.829l6.364-6.364a2 2 0 1 1 2.829 2.829l-1.768 1.767a2 2 0 1 1 2.828 2.829zM21.485 5.343a2 2 0 1 1-2.828-2.829l-1.768 1.768a2 2 0 1 1-2.828-2.829L2.45 13.381a2 2 0 1 1 2.828 2.829l1.768-1.768a2 2 0 1 1 2.828 2.829z"/>',
  waves: '<path d="M2 12c2-2 4-2 6 0s4 2 6 0 4-2 6 0M2 17c2-2 4-2 6 0s4 2 6 0 4-2 6 0M2 7c2-2 4-2 6 0s4 2 6 0 4-2 6 0"/>',
  sparkle: '<path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9zM19 17l.7 1.8 1.8.7-1.8.7L19 22l-.7-1.8-1.8-.7 1.8-.7z"/>',
  smile: '<circle cx="12" cy="12" r="9"/><path d="M8 14s1.5 2 4 2 4-2 4-2M9 9h.01M15 9h.01"/>',
  wine: '<path d="M8 22h8M7 10h10M12 15v7M19 3l-7 8-7-8z"/>',
  users: '<path d="M17 21v-2a4 4 0 0 0-4-4H5a4 4 0 0 0-4 4v2M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM23 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75"/>',
  palette: '<circle cx="13.5" cy="6.5" r=".6"/><circle cx="17.5" cy="10.5" r=".6"/><circle cx="8.5" cy="7.5" r=".6"/><circle cx="6.5" cy="12.5" r=".6"/><path d="M12 2C6.5 2 2 6.5 2 12s4.5 10 10 10c.926 0 1.648-.746 1.648-1.688 0-.437-.18-.835-.437-1.125-.29-.289-.438-.652-.438-1.125a1.64 1.64 0 0 1 1.668-1.668h1.996c3.051 0 5.555-2.503 5.555-5.554C21.965 6.012 17.461 2 12 2z"/>'
};
const F = {
  heart: '<path d="M12 21s-7.5-4.6-9.5-9.3A5.4 5.4 0 0 1 12 6.3a5.4 5.4 0 0 1 9.5 5.4C19.5 16.4 12 21 12 21z"/>',
  star: '<path d="m12 3 2.8 5.9 6.4.8-4.7 4.4 1.2 6.4L12 17.5 6.3 20.5l1.2-6.4L2.8 9.7l6.4-.8z"/>',
  home: '<path d="m3 11 9-8 9 8v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"/>',
  user: '<path d="M12 12a4.5 4.5 0 1 0 0-9 4.5 4.5 0 0 0 0 9zM3 21a9 9 0 0 1 18 0z"/>',
  map: '<path d="M9 4 3 6v14l6-2 6 2 6-2V4l-6 2-6-2z"/>',
  plus: '<path fill-rule="evenodd" d="M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm5 11h-4v4h-2v-4H7v-2h4V7h2v4h4z"/>',
  message: '<path d="M12 3C6.5 3 2 6.9 2 11.7c0 2.7 1.4 5.1 3.6 6.7L5 21.5l4-1.6c.9.2 1.9.4 3 .4 5.5 0 10-3.9 10-8.6S17.5 3 12 3z"/>'
};
const ic = (n, cls) => `<svg class="ic ${cls || ""}" viewBox="0 0 24 24" ${STROKE}>${P[n]}</svg>`;
const fi = (n, cls) => `<svg class="ic ${cls || ""}" viewBox="0 0 24 24" fill="currentColor">${F[n]}</svg>`;

// 店铺分类（tb_shop_type）
const TYPES = [
  ["美食", "food", "#FF9500"], ["KTV", "music", "#FF2D55"], ["丽人·美发", "scissors", "#AF52DE"], ["健身运动", "dumbbell", "#007AFF"], ["按摩·足疗", "waves", "#5AC8FA"],
  ["美容SPA", "sparkle", "#FF6482"], ["亲子游乐", "smile", "#34C759"], ["酒吧", "wine", "#5856D6"], ["轰趴馆", "users", "#FF9F0A"], ["美睫·美甲", "palette", "#FF3B30"]
];
// 热门笔记（tb_blog，标题来自真实数据）
const BLOGS = [
  { title: "无尽浪漫的夜晚丨在万花丛中摇晃着红酒杯品战斧牛排", img: "imgs/b27.jpg", name: "王小明", liked: 328, av: "imgs/b06.jpg" },
  { title: "人均30，杭州这家港式茶餐厅我疯狂打call", img: "imgs/b02.jpg", name: "李同学", liked: 1024, av: "imgs/b12.jpg" },
  { title: "杭州周末好去处｜运河边的宝藏餐厅", img: "imgs/b05.jpg", name: "阿宁", liked: 856, av: "imgs/b14.jpg" },
  { title: "铜锅涮羊肉，冬天就该这么吃", img: "imgs/b25.jpg", name: "吃货一枚", liked: 731, av: "imgs/b26.jpg" },
  { title: "深夜的一碗汤面，暖到心里", img: "imgs/b18.jpg", name: "小鱼干", liked: 512, av: "imgs/b36.jpg" },
  { title: "香辣蟹，越辣越上头", img: "imgs/b29.jpg", name: "Vicky", liked: 290, av: "imgs/b09.jpg" }
];
// 商户（tb_shop）
const SHOPS = [
  { id: 1, name: "103茶餐厅", area: "大关", address: "金华路锦昌文华苑29号", price: 80, score: 4.2, comments: 1235, hours: "10:00-22:00", img: "imgs/b02.jpg", dist: "1.2km" },
  { id: 2, name: "蔡馬洪涛烤肉·老北京铜锅涮羊肉", area: "拱宸桥/上塘", address: "上塘路1035号", price: 85, score: 4.6, comments: 2160, hours: "11:30-03:00", img: "imgs/b25.jpg", dist: "2.4km" },
  { id: 3, name: "新白鹿餐厅(运河上街店)", area: "运河上街", address: "台州路2号运河上街购物中心F5", price: 61, score: 4.7, comments: 12035, hours: "10:30-21:00", img: "imgs/b37.jpg", dist: "2.1km" },
  { id: 4, name: "Mamala(杭州远洋乐堤港店)", area: "拱宸桥/上塘", address: "丽水路66号远洋乐堤港商城2期B115", price: 290, score: 4.9, comments: 13519, hours: "11:00-22:00", img: "imgs/b05.jpg", dist: "3.0km" },
  { id: 5, name: "海底捞火锅(水晶城购物中心店）", area: "大关", address: "上塘路458号水晶城购物中心F6", price: 104, score: 4.9, comments: 4125, hours: "10:00-07:00", img: "imgs/b32.jpg", dist: "1.8km" },
  { id: 6, name: "浅草屋寿司（运河上街店）", area: "运河上街", address: "拱墅区金华路80号运河上街B1", price: 88, score: 4.6, comments: 2406, hours: "11:00-21:30", img: "imgs/b30.jpg", dist: "2.2km" }
];
// 代金券（tb_voucher / tb_seckill_voucher），金额单位：分
const VOUCHERS = [
  { title: "50元代金券", sub: "周一至周日均可使用 · 全场通用", pay: 4500, actual: 5000, stock: 88, seckill: true, time: "10:00-22:00" },
  { title: "100元代金券", sub: "周一至周五 · 免预约 · 可叠加", pay: 8800, actual: 10000, seckill: false }
];
const USER = { name: "王小明", city: "杭州", av: "imgs/b06.jpg" };
const yuan = (cents) => (cents / 100).toFixed(0);
