import type { SchoolRef } from '../types'

export interface ProvinceData {
  name: string
  short: string
  /** 该省专升本常见考试科目（用于表单默认值，各省以当年公告为准） */
  subjects: { name: string; full: string }[]
  /** 示例院校参考分，满分按 450 折算，仅用于界面演示 */
  schools: SchoolRef[]
}

const genericSubjects = [
  { name: '公共英语', full: '150' },
  { name: '专业综合（一）', full: '150' },
  { name: '专业综合（二）', full: '150' },
]

/** 未收录省份时的通用科目库（科目一律由数据库下发，不接受手填） */
const commonSubjects = [
  { name: '公共英语', full: '150' },
  { name: '专业综合', full: '150' },
  { name: '计算机基础', full: '150' },
  { name: '大学语文', full: '150' },
  { name: '高等数学', full: '150' },
]

export const PROVINCES: ProvinceData[] = [
  {
    name: '四川省',
    short: '四川',
    subjects: [
      { name: '大学英语', full: '150' },
      { name: '计算机基础', full: '150' },
      { name: '专业课综合', full: '150' },
    ],
    schools: [
      {
        name: '四川师范大学', line: 385,
        type: '公办',
      },
      {
        name: '西华大学', line: 368,
        type: '公办',
      },
      {
        name: '成都大学', line: 356,
        type: '公办',
      },
      {
        name: '四川轻化工大学', line: 330,
        type: '公办',
      },
      {
        name: '绵阳师范学院', line: 312,
        type: '公办',
      },
      {
        name: '四川工商学院', line: 268,
        type: '民办',
      },
    ],
  },
  {
    name: '河南省',
    short: '河南',
    subjects: [
      { name: '英语', full: '150' },
      { name: '专业综合', full: '300' },
    ],
    schools: [
      {
        name: '河南财经政法大学', line: 392,
        type: '公办',
      },
      {
        name: '河南农业大学', line: 375,
        type: '公办',
      },
      {
        name: '洛阳师范学院', line: 352,
        type: '公办',
      },
      {
        name: '河南工程学院', line: 330,
        type: '公办',
      },
      {
        name: '黄河科技学院', line: 275,
        type: '民办',
      },
    ],
  },
  {
    name: '山东省',
    short: '山东',
    subjects: [
      { name: '英语', full: '100' },
      { name: '计算机', full: '100' },
      { name: '大学语文', full: '100' },
      { name: '高等数学', full: '100' },
    ],
    schools: [
      {
        name: '山东交通学院', line: 350,
        type: '公办',
      },
      {
        name: '临沂大学', line: 342,
        type: '公办',
      },
      {
        name: '潍坊学院', line: 330,
        type: '公办',
      },
      {
        name: '山东英才学院', line: 258,
        type: '民办',
      },
    ],
  },
  {
    name: '广东省',
    short: '广东',
    subjects: [
      { name: '政治理论', full: '100' },
      { name: '英语', full: '100' },
      { name: '专业基础课', full: '100' },
      { name: '专业综合课', full: '200' },
    ],
    schools: [
      {
        name: '广东技术师范大学', line: 380,
        type: '公办',
      },
      {
        name: '韶关学院', line: 352,
        type: '公办',
      },
      {
        name: '韩山师范学院', line: 345,
        type: '公办',
      },
      {
        name: '广东白云学院', line: 260,
        type: '民办',
      },
    ],
  },
  {
    name: '江苏省',
    short: '江苏',
    subjects: [
      { name: '大学语文/高等数学', full: '150' },
      { name: '英语', full: '150' },
      { name: '专业综合', full: '150' },
    ],
    schools: [
      {
        name: '江苏理工学院', line: 372,
        type: '公办',
      },
      {
        name: '盐城师范学院', line: 360,
        type: '公办',
      },
      {
        name: '淮阴工学院', line: 344,
        type: '公办',
      },
      {
        name: '三江学院', line: 280,
        type: '民办',
      },
    ],
  },
  {
    name: '浙江省',
    short: '浙江',
    subjects: [
      { name: '大学语文', full: '150' },
      { name: '英语', full: '150' },
      { name: '高等数学', full: '150' },
    ],
    schools: [
      {
        name: '浙江科技大学', line: 378,
        type: '公办',
      },
      {
        name: '湖州师范学院', line: 362,
        type: '公办',
      },
      {
        name: '台州学院', line: 348,
        type: '公办',
      },
      {
        name: '浙江树人学院', line: 275,
        type: '民办',
      },
    ],
  },
  {
    name: '湖北省',
    short: '湖北',
    subjects: genericSubjects,
    schools: [
      {
        name: '湖北经济学院', line: 370,
        type: '公办',
      },
      {
        name: '湖北工程学院', line: 348,
        type: '公办',
      },
      {
        name: '黄冈师范学院', line: 336,
        type: '公办',
      },
      {
        name: '武昌首义学院', line: 272,
        type: '民办',
      },
    ],
  },
  {
    name: '湖南省',
    short: '湖南',
    subjects: genericSubjects,
    schools: [
      {
        name: '湖南财政经济学院', line: 366,
        type: '公办',
      },
      {
        name: '湖南工程学院', line: 350,
        type: '公办',
      },
      {
        name: '衡阳师范学院', line: 334,
        type: '公办',
      },
      {
        name: '湖南涉外经济学院', line: 270,
        type: '民办',
      },
    ],
  },
]

const fallback: ProvinceData = {
  name: '',
  short: '',
  subjects: commonSubjects,
  schools: [],
}

export function getProvince(name: string): ProvinceData {
  const hit = PROVINCES.find((p) => p.name === name)
  if (hit) return hit
  if (!name) return { name: '', short: '', subjects: [], schools: [] }
  return { ...fallback, name, short: name }
}

export function shortName(name: string): string {
  return name.replace(/(省|市|壮族自治区|回族自治区|维吾尔自治区|自治区)$/, '') || name
}
