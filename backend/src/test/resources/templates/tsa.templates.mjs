// TSA (Đánh giá tư duy) templates, specification R-2 to R-7 and appendices A and B.
// Rows name MAPID nodes by code (spec R-6, P-4); TemplateMapidResolver turns them into this environment's nodes.
import {assignGroups} from './groups.mjs';

// Names shown beside a code that has no node yet, as in the MAPID tree loaded on 2026-11-30.
const nodeNames = {
  '0D1': 'Mệnh đề. Tập hợp',
  '0D7': 'Bất phương trình bậc hai một ẩn',
  '0H4': 'Hệ thức lượng trong tam giác',
  '0H5': 'Véctơ',
  '0H9': 'Phương pháp toạ độ trong mặt phẳng Oxy',
  '0D8': 'Đại số tổ hợp',
  '1D1': 'Hàm số lượng giác và phương trình lượng giác',
  '1D2': 'Dãy số. Cấp số cộng. Cấp số nhân',
  '1D3': 'Giới hạn. Hàm số liên tục',
  '1D6': 'Hàm số mũ và hàm số lôgarít',
  '1D7': 'Đạo hàm',
  '1H8': 'Quan hệ vuông góc trong không gian',
  '1D5': 'Các số đặc trưng đo xu thế trung tâm cho mẫu số liệu ghép nhóm',
  '1D9': 'Xác suất',
  '2D1': 'Ứng dụng đạo hàm để khảo sát hàm số',
  '2D4': 'Nguyên hàm, tích phân và ứng dụng',
  '2H2': 'Tọa độ của véc-tơ trong không gian',
  '2H5': 'Phương trình mặt phẳng, đường thẳng, mặt cầu trong không gian Oxyz',
  '2D3': 'Các số đặc trưng đo mức độ phân tán cho mẫu số liệu ghép nhóm',
  'TOAN12-152': 'Xác suất có điều kiện',
  'TOAN12-213': 'Tư duy logic',
  'TOAN12-13145': 'Bài toán số học, tư duy',
  'TOAN12-204': 'Ứng dụng toán học để giải quyết 1 số bài toán tối ưu',
  'VAN12-13282': 'ĐGTD Bách Khoa',
  'LY10-3994': 'Động học',
  'LY10-4040': 'Động lực học',
  'LY10-4086': 'Công, năng lượng, công suất',
  'LY10-4104': 'Động lượng',
  'LY11-2342': 'Dao động',
  'LY11-2381': 'Sóng',
  'LY11-2413': 'Điện trường',
  'LY11-2449': 'Dòng điện. Mạch điện',
  'LY12-834': 'Vật lí nhiệt',
  'LY12-851': 'Khí lí tưởng',
  'LY12-868': 'Từ trường',
  'LY12-895': 'Vật lí hạt nhân',
  'HOA10-12911': 'Cấu tạo nguyên tử',
  'HOA10-12923': 'Bảng tuần hoàn các nguyên tố hoá học',
  'HOA10-12959': 'Năng lượng hoá học',
  'HOA10-12965': 'Tốc độ phản ứng',
  'HOA11-2483': 'Cân bằng hoá học',
  'HOA11-2496': 'Nitrogen - Sulfur',
  'HOA11-2534': 'Đại cương về hoá học hữu cơ',
  'HOA11-2552': 'Hydrocarbon',
  'HOA11-2576': 'Dẫn xuất halogen - Alcohol - Phenol',
  'HOA11-2595': 'Hợp chất carbonyl - Carboxylic acid',
  'HOA12-943': 'Ester - Lipid',
  'HOA12-961': 'Carbohydrate',
  'HOA12-980': 'Hợp chất chứa nitrogen',
  'HOA12-1003': 'Polymer',
  'HOA12-1024': 'Pin điện',
  'HOA12-1033': 'Điện phân',
  'HOA12-1040': 'Đại cương về kim loại',
  'SINH10-4223': 'Cấu trúc của tế bào',
  'SINH10-4237': 'Trao đổi chất và chuyển hoá năng lượng trong tế bào',
  'SINH10-4256': 'Sinh học vi sinh vật',
  'SINH11-12819': 'Trao đổi chất và chuyển hoá năng lượng',
  'SINH11-12866': 'Cảm ứng ở sinh vật',
  'SINH11-12882': 'Sinh trưởng và phát triển ở sinh vật',
  'SINH12-1144': 'Di truyền phân tử',
  'SINH12-1164': 'Di truyền Nhiễm sắc thể',
  'SINH12-1197': 'Di truyền quần thể',
  'SINH12-1203': 'Bằng chứng và các học thuyết tiến hoá',
  'SINH12-1225': 'Môi trường và quần thể sinh vật',
  'SINH12-1239': 'Quần xã sinh vật và hệ sinh thái'
};
const nodes = codes => codes.map(code => {
  if (!nodeNames[code]) throw new Error(`No name for MAPID code ${code}`);
  return {code, name: nodeNames[code]};
});
const grades = ['G10', 'G11', 'G12'];
const values = (codes, counts) => codes.flatMap((code, i) => counts[i] ? [{code, value: counts[i]}] : []);
const matrix = (byGrade, levels, byDifficulty) => ({
  mode: 'SEPARATE', unit: 'COUNT', basis: 'QUESTION', gradeEnforcement: 'REQUIRED', difficultyEnforcement: 'REQUIRED',
  byGrade: values(grades, byGrade), byDifficulty: values(levels, byDifficulty)
});
const shapes = {SINGLE_CHOICE: {optionsIn: [4]}, TRUE_FALSE: {statementsIn: [3, 4]}};
const shaped = type => shapes[type] ? {itemShape: shapes[type]} : {};
const block = (name, questionType, questionCount, extra = {}) =>
  ({name, questionType, questionCount, requiredPointsPerQuestion: 1, ...extra});
const source = (codes, extra) => ({type: 'SOURCE', ...extra, unresolved: nodes(codes)});

// [chuyên đề, lớp, nội dung, dạng, mức, mã nút]: appendix A, in position order.
const TN = 'SINGLE_CHOICE', DS = 'TRUE_FALSE', DIEN = 'SHORT_ANSWER', KT = 'MATCHING';
const positions = [
  ['Mệnh đề – Tập hợp', 10, 'Tập hợp, phép toán tập hợp', TN, 'NB', ['0D1']],
  ['BPT – Hệ BPT', 10, 'Bất phương trình bậc hai, dấu tam thức', TN, 'TH', ['0D7']],
  ['Hệ thức lượng', 10, 'Bài toán thực tế hệ thức lượng trong tam giác', DIEN, 'VD', ['0H4']],
  ['Vectơ', 10, 'Phép toán vectơ, tích vô hướng', TN, 'TH', ['0H5']],
  ['Hình Oxy', 10, 'Đường thẳng – đường tròn', DS, 'VD', ['0H9']],
  ['Tổ hợp – Đếm', 10, 'Quy tắc đếm, hoán vị, chỉnh hợp, tổ hợp', DIEN, 'TH', ['0D8']],
  ['Lượng giác', 11, 'Công thức lượng giác', TN, 'NB', ['1D1']],
  ['Lượng giác', 11, 'Phương trình lượng giác', TN, 'TH', ['1D1']],
  ['Lượng giác', 11, 'Mô hình thực tế hàm lượng giác (dao động, chu kỳ)', DIEN, 'VD', ['1D1']],
  ['Dãy số – Cấp số', 11, 'Bài toán thực tế cấp số cộng', DIEN, 'TH', ['1D2']],
  ['Dãy số – Cấp số', 11, 'Cấp số nhân', TN, 'TH', ['1D2']],
  ['Giới hạn', 11, 'Giới hạn dãy số, hàm số', TN, 'TH', ['1D3']],
  ['Giới hạn', 11, 'Hàm số liên tục', DS, 'TH', ['1D3']],
  ['Mũ – Loga', 11, 'Tính chất lũy thừa, logarit', TN, 'NB', ['1D6']],
  ['Mũ – Loga', 11, 'Phương trình, bất phương trình mũ – logarit', TN, 'TH', ['1D6']],
  ['Mũ – Loga', 11, 'Thực tế: lãi suất, tăng trưởng, phân rã', DIEN, 'VD', ['1D6']],
  ['Đạo hàm', 11, 'Ý nghĩa vật lí của đạo hàm (vận tốc, gia tốc)', DIEN, 'VD', ['1D7']],
  ['Quan hệ vuông góc', 11, 'Góc giữa đường thẳng và mặt phẳng', TN, 'TH', ['1H8']],
  ['Quan hệ vuông góc', 11, 'Khoảng cách', TN, 'VD', ['1H8']],
  ['Thống kê', 11, 'Số đặc trưng mẫu số liệu ghép nhóm', DS, 'TH', ['1D5']],
  ['Xác suất', 11, 'Xác suất cổ điển, quy tắc cộng – nhân', DIEN, 'VD', ['1D9']],
  ['Hàm số', 12, 'Tính đơn điệu', TN, 'TH', ['2D1']],
  ['Hàm số', 12, 'Cực trị', DS, 'TH', ['2D1']],
  ['Hàm số', 12, 'GTLN – GTNN, bài toán tối ưu thực tế', DIEN, 'VD', ['2D1']],
  ['Hàm số', 12, 'Tiệm cận', TN, 'NB', ['2D1']],
  ['Hàm số', 12, 'Đọc đồ thị, bảng biến thiên', KT, 'TH', ['2D1']],
  ['Hàm số', 12, 'Tương giao đồ thị có tham số m', TN, 'VDC', ['2D1']],
  ['Nguyên hàm – Tích phân', 12, 'Công thức nguyên hàm', TN, 'TH', ['2D4']],
  ['Nguyên hàm – Tích phân', 12, 'Tính chất và cách tính tích phân', DS, 'VD', ['2D4']],
  ['Nguyên hàm – Tích phân', 12, 'Ứng dụng tính diện tích, thể tích', DIEN, 'VD', ['2D4']],
  ['Nguyên hàm – Tích phân', 12, 'Bài toán chuyển động', TN, 'VD', ['2D4']],
  ['Hình Oxyz', 12, 'Vectơ và tọa độ trong không gian', TN, 'TH', ['2H2']],
  ['Hình Oxyz', 12, 'Phương trình mặt phẳng, đường thẳng', DS, 'VD', ['2H5']],
  ['Hình Oxyz', 12, 'Mặt cầu', TN, 'VD', ['2H5']],
  ['Hình Oxyz', 12, 'Bài toán thực tế trong không gian (khoảng cách, vị trí)', DIEN, 'VDC', ['2H2', '2H5']],
  ['Thống kê', 12, 'Độ phân tán: khoảng tứ phân vị, phương sai, độ lệch chuẩn', TN, 'TH', ['2D3']],
  ['Xác suất có điều kiện', 12, 'Xác suất có điều kiện', DS, 'VD', ['TOAN12-152']],
  ['Xác suất có điều kiện', 12, 'Xác suất toàn phần, công thức Bayes', KT, 'VDC', ['TOAN12-152']],
  // D-13, D-13a: the two "Tổng hợp" rows filter by grade 12.
  ['Tổng hợp', 12, 'Suy luận logic, bài toán số học', DIEN, 'VDC', ['TOAN12-213', 'TOAN12-13145']],
  ['Tổng hợp', 12, 'Mô hình hóa – tối ưu nhiều bước', TN, 'VDC', ['TOAN12-204']]
];
const mathLevels = ['NB', 'TH', 'VD', 'VDC'];
const mathByPosition = () => ({
  subjectCode: 'TOAN', questionCount: 40, layoutMode: 'POSITION', mapidMode: 'MATRIX',
  blocks: positions.map(([topic, grade, content, type, level]) => block(content, type, 1, {
    positionRow: true, topicLabel: topic, ...shaped(type),
    matrix: matrix([10, 11, 12].map(g => Number(g === grade)), mathLevels, mathLevels.map(l => Number(l === level)))
  })),
  mapidRules: positions.map(([, , , , , codes], i) => source(codes, {row: i + 1}))
});
const mathCustom = () => ({
  subjectCode: 'TOAN', questionCount: 40, layoutMode: 'CUSTOM', mapidMode: 'ALL',
  matrix: matrix([6, 15, 19], mathLevels, [4, 17, 14, 5]),
  blocks: [['Một lựa chọn', TN, 20], ['Điền đáp án', DIEN, 11], ['Đúng/Sai', DS, 7], ['Kéo thả', KT, 2]]
    .map(([name, type, count]) => block(name, type, count, shaped(type)))
});

// [kỹ năng, dạng, mức]: spec R-4, one set of ten child questions; the skill is a label (D-18).
const skills = [
  ['Ý chính, chủ đề của bài/đoạn', TN, 'TH'], ['Thông tin chi tiết được nêu trực tiếp', TN, 'NB'],
  ['Thông tin chi tiết – nhận định đúng/sai', DS, 'TH'], ['Nghĩa của từ/thuật ngữ trong ngữ cảnh', TN, 'NB'],
  ['Mục đích, chức năng của một đoạn/chi tiết', TN, 'TH'], ['Cấu trúc lập luận, quan hệ giữa các ý', TN, 'VD'],
  ['Suy luận thông tin không nêu trực tiếp', TN, 'VD'], ['Đọc – so sánh số liệu, bảng biểu trong bài', DS, 'VD'],
  ['Thái độ, quan điểm của tác giả', TN, 'TH'], ['Hoàn thành đoạn tóm tắt', KT, 'VD']
];
const reading = () => ({
  subjectCode: 'VAN', questionCount: 20, mapidMode: 'MATRIX',
  blocks: [block('Bài đọc', 'QUESTION_SET', 20, {
    setCount: 2, setSize: 10,
    childConditions: skills.map(([label, answerType, difficultyCode], i) =>
      ({from: i + 1, to: i + 1, nodeIds: [], answerType, ...shaped(answerType), difficultyCode, label}))
  })],
  mapidRules: [source(['VAN12-13282'], {row: 1})]
});

// [lớp, chuyên đề, [NB, TH, VD], mã nút]: appendix B.
const scienceLevels = ['NB', 'TH', 'VD'];
const science = {
  LY: {count: 14, grades: [5, 5, 4], levels: [3, 5, 6], rows: [
    [10, 'Động học (chuyển động thẳng, ném)', [1, 1, 0], ['LY10-3994']],
    [10, 'Động lực học, các lực cơ học', [0, 1, 0], ['LY10-4040']],
    [10, 'Năng lượng, công, công suất', [0, 0, 1], ['LY10-4086']],
    [10, 'Động lượng', [0, 0, 1], ['LY10-4104']],
    [11, 'Dao động', [0, 1, 0], ['LY11-2342']],
    [11, 'Sóng', [1, 0, 0], ['LY11-2381']],
    [11, 'Điện trường', [0, 0, 1], ['LY11-2413']],
    [11, 'Dòng điện, mạch điện', [0, 1, 1], ['LY11-2449']],
    [12, 'Vật lí nhiệt, khí lí tưởng', [1, 0, 1], ['LY12-834', 'LY12-851']],
    [12, 'Từ trường, cảm ứng điện từ', [0, 0, 1], ['LY12-868']],
    [12, 'Vật lí hạt nhân, phóng xạ', [0, 1, 0], ['LY12-895']]
  ]},
  HOA: {count: 13, grades: [3, 5, 5], levels: [3, 6, 4], rows: [
    [10, 'Cấu tạo nguyên tử, bảng tuần hoàn', [1, 0, 0], ['HOA10-12911', 'HOA10-12923']],
    [10, 'Năng lượng hóa học', [0, 1, 0], ['HOA10-12959']],
    [10, 'Tốc độ phản ứng', [0, 0, 1], ['HOA10-12965']],
    [11, 'Cân bằng hóa học', [0, 1, 0], ['HOA11-2483']],
    [11, 'Nitrogen, sulfur', [1, 0, 0], ['HOA11-2496']],
    [11, 'Đại cương hóa hữu cơ, hydrocarbon', [0, 1, 0], ['HOA11-2534', 'HOA11-2552']],
    [11, 'Dẫn xuất halogen, alcohol, phenol', [0, 0, 1], ['HOA11-2576']],
    [11, 'Hợp chất carbonyl, carboxylic acid', [0, 1, 0], ['HOA11-2595']],
    [12, 'Ester – lipid', [0, 0, 1], ['HOA12-943']],
    [12, 'Carbohydrate', [1, 0, 0], ['HOA12-961']],
    [12, 'Hợp chất chứa nitrogen, polymer', [0, 1, 0], ['HOA12-980', 'HOA12-1003']],
    [12, 'Pin điện, điện phân', [0, 0, 1], ['HOA12-1024', 'HOA12-1033']],
    [12, 'Kim loại', [0, 1, 0], ['HOA12-1040']]
  ]},
  SINH: {count: 13, grades: [3, 3, 7], levels: [3, 6, 4], rows: [
    [10, 'Cấu trúc tế bào', [1, 0, 0], ['SINH10-4223']],
    [10, 'Trao đổi chất, enzyme', [0, 1, 0], ['SINH10-4237']],
    [10, 'Vi sinh vật', [0, 0, 1], ['SINH10-4256']],
    [11, 'Trao đổi chất ở thực vật', [0, 1, 0], ['SINH11-12819']],
    [11, 'Trao đổi chất ở động vật', [0, 1, 0], ['SINH11-12819']],
    [11, 'Cảm ứng, sinh trưởng và phát triển', [1, 0, 0], ['SINH11-12866', 'SINH11-12882']],
    [12, 'Di truyền phân tử', [1, 1, 0], ['SINH12-1144']],
    [12, 'Di truyền nhiễm sắc thể, quy luật di truyền', [0, 1, 1], ['SINH12-1164']],
    [12, 'Di truyền quần thể', [0, 0, 1], ['SINH12-1197']],
    [12, 'Tiến hóa', [0, 1, 0], ['SINH12-1203']],
    [12, 'Sinh thái học', [0, 0, 1], ['SINH12-1225', 'SINH12-1239']]
  ]}
};
const scienceSection = subjectCode => {
  const {count, grades: byGrade, levels, rows} = science[subjectCode];
  return {
    subjectCode, questionCount: count, mapidMode: 'ALL', matrix: matrix(byGrade, scienceLevels, levels),
    answerQuotas: {unit: 'COUNT', items: [{answerType: DIEN, value: 1, operator: 'AT_LEAST',
      answerFormats: ['INTEGER', 'DECIMAL', 'FRACTION']}]},
    blocks: [block('Chùm', 'QUESTION_SET', count, {setCountRange: {min: 3, max: 3}, setSizeRange: {min: 4, max: 5}})],
    topicMatrix: rows.map(([grade, name, counts, codes]) => ({
      name, gradeCode: `G${grade}`, unresolved: nodes(codes), enforcement: 'REQUIRED',
      cells: values(scienceLevels, counts).map(({code, value}) => ({difficultyCode: code, count: value}))
    }))
  };
};

const part = (name, durationMinutes, sections) => {
  const count = sections.reduce((sum, section) => sum + section.questionCount, 0);
  return {name, durationMinutes, questionCount: count, questionCountOnPaper: count, questionCountRequired: count,
    maxPoints: count, participation: {mode: 'ALL'}, sections, options: []};
};
const mathPart = () => part('Tư duy Toán học', 60, [mathByPosition()]);
const readingPart = () => part('Tư duy Đọc hiểu', 30, [reading()]);
const sciencePart = () => part('Tư duy Khoa học', 60, ['LY', 'HOA', 'SINH'].map(scienceSection));

const groupSuffix = {TOAN: block => block.positionRow ? 'POSITION' : block.questionType, VAN: () => 'READING',
  LY: () => 'CLUSTER', HOA: () => 'CLUSTER', SINH: () => 'CLUSTER'};
const template = (code, scope, partCode, subjectCode, parts, durationMinutes, title) => {
  const count = parts.reduce((sum, part) => sum + part.questionCount, 0);
  const result = {code, kindCode: 'TSA', scope, partCode, subjectCode, structureYear: 2026, matrixYear: 2026,
    timing: 'PER_PART', durationMinutes, maxScore: count, expertNote: 'Ánh xạ MAPID là ứng viên cấp chương, chờ chuyên môn xác nhận.',
    label: `TSA – ${title}`,
    summary: `${count} câu, thang ${count} điểm${durationMinutes ? `, ${durationMinutes} phút` : ''}.`,
    buildMode: 'STANDARD', isDefault: true, expected: {questions: count, maxPoints: count},
    structure: {parts, examQuotas: []}};
  assignGroups(result, ({block, subjectCode}) => `TSA_${subjectCode}_${groupSuffix[subjectCode](block)}`);
  return result;
};
const subject = (code, name, section) =>
  template(`TSA_SUBJECT_${code}`, 'SUBJECT', null, code, [part(name, null, [section])], null, name);

export default [
  template('TSA_FULL', 'FULL', null, null, [mathPart(), readingPart(), sciencePart()], 150, 'Đầy đủ'),
  template('TSA_PART_MATH', 'PART', 'MATH', null, [mathPart()], 60, 'Tư duy Toán học'),
  template('TSA_PART_READING', 'PART', 'READING', null, [readingPart()], 30, 'Tư duy Đọc hiểu'),
  template('TSA_PART_SCIENCE', 'PART', 'SCIENCE', null, [sciencePart()], 60, 'Tư duy Khoa học'),
  subject('TOAN', 'Toán', mathCustom()),
  subject('VAN', 'Đọc hiểu', reading()),
  subject('LY', 'Vật lí', scienceSection('LY')),
  subject('HOA', 'Hóa học', scienceSection('HOA')),
  subject('SINH', 'Sinh học', scienceSection('SINH'))
];
