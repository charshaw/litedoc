import { strFromU8, strToU8, unzipSync, zipSync } from 'fflate'

const REL_NS = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships'
const LITEDOC_STATE_NS = 'urn:litedoc:spreadsheet-state:v1'
const LITEDOC_STATE_EXT_URI = '{8D6D8E54-2A91-4F66-A6C1-6F2E51D4A001}'
const UNIVER_APP_VERSION = '1.7.0'
const DEFAULT_ROW_HEIGHT = 24
const DEFAULT_COLUMN_WIDTH = 88

const THEME_COLORS = [
  '#FFFFFF', '#000000', '#E7E6E6', '#44546A', '#4472C4', '#ED7D31',
  '#A5A5A5', '#FFC000', '#5B9BD5', '#70AD47', '#0563C1', '#954F72',
]

const INDEXED_COLORS = [
  '#000000', '#FFFFFF', '#FF0000', '#00FF00', '#0000FF', '#FFFF00', '#FF00FF', '#00FFFF',
  '#000000', '#FFFFFF', '#FF0000', '#00FF00', '#0000FF', '#FFFF00', '#FF00FF', '#00FFFF',
  '#800000', '#008000', '#000080', '#808000', '#800080', '#008080', '#C0C0C0', '#808080',
  '#9999FF', '#993366', '#FFFFCC', '#CCFFFF', '#660066', '#FF8080', '#0066CC', '#CCCCFF',
  '#000080', '#FF00FF', '#FFFF00', '#00FFFF', '#800080', '#800000', '#008080', '#0000FF',
  '#00CCFF', '#CCFFFF', '#CCFFCC', '#FFFF99', '#99CCFF', '#FF99CC', '#CC99FF', '#FFCC99',
  '#3366FF', '#33CCCC', '#99CC00', '#FFCC00', '#FF9900', '#FF6600', '#666699', '#969696',
  '#003366', '#339966', '#003300', '#333300', '#993300', '#993366', '#333399', '#333333',
]

const BUILTIN_NUM_FORMATS = {
  1: '0',
  2: '0.00',
  3: '#,##0',
  4: '#,##0.00',
  9: '0%',
  10: '0.00%',
  11: '0.00E+00',
  12: '# ?/?',
  13: '# ??/??',
  14: 'mm-dd-yy',
  15: 'd-mmm-yy',
  16: 'd-mmm',
  17: 'mmm-yy',
  18: 'h:mm AM/PM',
  19: 'h:mm:ss AM/PM',
  20: 'h:mm',
  21: 'h:mm:ss',
  22: 'm/d/yy h:mm',
  37: '#,##0 ;(#,##0)',
  38: '#,##0 ;[Red](#,##0)',
  39: '#,##0.00;(#,##0.00)',
  40: '#,##0.00;[Red](#,##0.00)',
  49: '@',
}

const BORDER_IMPORT = {
  thin: 1,
  hair: 2,
  dotted: 3,
  dashed: 4,
  dashDot: 5,
  dashDotDot: 6,
  double: 7,
  medium: 8,
  mediumDashed: 9,
  mediumDashDot: 10,
  mediumDashDotDot: 11,
  slantDashDot: 12,
  thick: 13,
}

const BORDER_EXPORT = Object.fromEntries(
  Object.entries(BORDER_IMPORT).map(([name, value]) => [value, name]),
)

const HORIZONTAL_IMPORT = {
  left: 1,
  center: 2,
  right: 3,
  justify: 4,
  fill: 4,
  distributed: 6,
}

const HORIZONTAL_EXPORT = {
  1: 'left',
  2: 'center',
  3: 'right',
  4: 'justify',
  6: 'distributed',
}

const VERTICAL_IMPORT = {
  top: 1,
  center: 2,
  bottom: 3,
  justify: 2,
  distributed: 2,
}

const VERTICAL_EXPORT = {
  1: 'top',
  2: 'center',
  3: 'bottom',
}

function byLocalName(root, name) {
  if (!root) return []
  return Array.from(root.getElementsByTagNameNS('*', name))
}

function childByName(root, name) {
  if (!root) return null
  const element = root.nodeType === 9 ? root.documentElement : root
  return Array.from(element?.children || []).find((node) => node.localName === name) || null
}

function childrenByName(root, name) {
  if (!root) return []
  const element = root.nodeType === 9 ? root.documentElement : root
  return Array.from(element?.children || []).filter((node) => node.localName === name)
}

function attr(node, name, fallback = '') {
  if (!node) return fallback
  const value = node.getAttribute(name)
  return value == null ? fallback : value
}

function parseXml(archive, path) {
  const data = archive[path]
  if (!data) return null
  const document = new DOMParser().parseFromString(strFromU8(data), 'application/xml')
  if (byLocalName(document, 'parsererror').length) {
    throw new Error(`XLSX 内部 XML 无法解析：${path}`)
  }
  return document
}

function resolveZipPath(base, target) {
  if (!target) return ''
  if (target.startsWith('/')) return target.slice(1)
  const parts = `${base ? `${base}/` : ''}${target}`.split('/')
  const resolved = []
  for (const part of parts) {
    if (!part || part === '.') continue
    if (part === '..') resolved.pop()
    else resolved.push(part)
  }
  return resolved.join('/')
}

function normalizeColor(rgb) {
  if (!rgb) return null
  const value = String(rgb).trim().replace(/^#/, '').toUpperCase()
  if (/^[0-9A-F]{8}$/.test(value)) return `#${value.slice(2)}`
  if (/^[0-9A-F]{6}$/.test(value)) return `#${value}`
  if (/^[0-9A-F]{3}$/.test(value)) {
    return `#${value.split('').map((char) => char + char).join('')}`
  }
  return null
}

function colorFromNode(node) {
  if (!node) return null
  const direct = normalizeColor(attr(node, 'rgb'))
  if (direct) return direct
  const theme = attr(node, 'theme')
  if (theme !== '') return THEME_COLORS[Number(theme)] || null
  const indexed = attr(node, 'indexed')
  if (indexed !== '') return INDEXED_COLORS[Number(indexed)] || null
  return null
}

function argbFromColor(value) {
  if (!value) return null
  const raw = String(value).trim()
  if (raw.startsWith('#')) {
    const hex = raw.slice(1).toUpperCase()
    if (/^[0-9A-F]{6}$/.test(hex)) return `FF${hex}`
    if (/^[0-9A-F]{8}$/.test(hex)) return hex
  }
  const rgb = raw.match(/^rgba?\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)/i)
  if (rgb) {
    return `FF${[rgb[1], rgb[2], rgb[3]].map((part) => Number(part).toString(16).padStart(2, '0')).join('')}`.toUpperCase()
  }
  return null
}

function boolFlag(node) {
  if (!node) return false
  const value = attr(node, 'val')
  return value === '' || value === '1' || value.toLowerCase() === 'true'
}

function columnIndex(reference) {
  const letters = String(reference || '').replace(/\d+/g, '').toUpperCase()
  let value = 0
  for (const char of letters) value = value * 26 + char.charCodeAt(0) - 64
  return Math.max(0, value - 1)
}

function columnName(index) {
  let value = index + 1
  let result = ''
  while (value > 0) {
    const remainder = (value - 1) % 26
    result = String.fromCharCode(65 + remainder) + result
    value = Math.floor((value - 1) / 26)
  }
  return result
}

function decodeCellRef(reference) {
  const match = String(reference || '').toUpperCase().match(/^([A-Z]+)(\d+)$/)
  if (!match) return null
  return { row: Number(match[2]) - 1, column: columnIndex(match[1]) }
}

function decodeRange(reference) {
  const [start, end = start] = String(reference || '').split(':')
  const from = decodeCellRef(start)
  const to = decodeCellRef(end)
  if (!from || !to) return null
  return {
    startRow: Math.min(from.row, to.row),
    endRow: Math.max(from.row, to.row),
    startColumn: Math.min(from.column, to.column),
    endColumn: Math.max(from.column, to.column),
  }
}

function encodeRange(range) {
  const start = `${columnName(range.startColumn)}${range.startRow + 1}`
  const end = `${columnName(range.endColumn)}${range.endRow + 1}`
  return start === end ? start : `${start}:${end}`
}

function parseAutoFilter(document) {
  const autoFilterNode = childByName(document, 'autoFilter')
  if (!autoFilterNode) return null
  const ref = decodeRange(attr(autoFilterNode, 'ref'))
  if (!ref) return null
  const filterColumns = []
  for (const columnNode of childrenByName(autoFilterNode, 'filterColumn')) {
    const relativeColumn = Number(attr(columnNode, 'colId', -1))
    if (!Number.isInteger(relativeColumn) || relativeColumn < 0) continue
    const colId = ref.startColumn + relativeColumn
    const criteria = { colId }

    const filtersNode = childByName(columnNode, 'filters')
    if (filtersNode) {
      const filters = childrenByName(filtersNode, 'filter')
        .map((item) => attr(item, 'val'))
        .filter((value) => value !== undefined)
      const blank = attr(filtersNode, 'blank') === '1' || attr(filtersNode, 'blank') === 'true'
      if (filters.length || blank) {
        criteria.filters = { filters }
        if (blank) criteria.filters.blank = true
      }
    }

    const customFiltersNode = childByName(columnNode, 'customFilters')
    if (customFiltersNode) {
      const customFilters = childrenByName(customFiltersNode, 'customFilter')
        .slice(0, 2)
        .map((item) => {
          const filter = { val: attr(item, 'val') }
          const operator = attr(item, 'operator')
          if (operator && operator !== 'equal') filter.operator = operator
          return filter
        })
      if (customFilters.length) {
        criteria.customFilters = { customFilters }
        if (attr(customFiltersNode, 'and') === '1' || attr(customFiltersNode, 'and') === 'true') {
          criteria.customFilters.and = 1
        }
      }
    }

    if (criteria.filters || criteria.customFilters) filterColumns.push(criteria)
  }
  return { ref, filterColumns }
}

function parseLitedocHiddenRows(document) {
  const stateNode = byLocalName(document, 'spreadsheetState')
    .find((node) => node.namespaceURI === LITEDOC_STATE_NS)
  if (!stateNode) return null
  return new Set(
    childrenByName(stateNode, 'hiddenRow')
      .map((node) => Number(attr(node, 'index')))
      .filter(Number.isInteger),
  )
}

function pointsToPixels(points) {
  return Math.max(1, Math.round(Number(points || 0) * 4 / 3))
}

function pixelsToPoints(pixels) {
  return Math.max(1, Number(pixels || DEFAULT_ROW_HEIGHT) * 0.75)
}

function excelWidthToPixels(width) {
  return Math.max(24, Math.round(Number(width || 0) * 7 + 5))
}

function pixelsToExcelWidth(pixels) {
  return Math.max(1, Number((Math.max(24, Number(pixels || DEFAULT_COLUMN_WIDTH)) - 5) / 7).toFixed(2))
}

function xmlEscape(value) {
  return String(value ?? '')
    .replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;')
}

function textFromNode(node) {
  if (!node) return ''
  return byLocalName(node, 't').map((item) => item.textContent || '').join('')
}

function parseSharedStrings(document) {
  if (!document) return []
  return byLocalName(document, 'si').map((item) => textFromNode(item))
}

function parseFont(node) {
  if (!node) return null
  const style = {}
  const family = childByName(node, 'rFont') || childByName(node, 'name')
  const fontFamily = attr(family, 'val')
  if (fontFamily) style.ff = fontFamily
  const size = Number(attr(childByName(node, 'sz'), 'val'))
  if (size > 0) style.fs = size
  if (boolFlag(childByName(node, 'b'))) style.bl = 1
  if (boolFlag(childByName(node, 'i'))) style.it = 1
  const underline = childByName(node, 'u')
  if (underline && attr(underline, 'val') !== 'none') style.ul = { s: 1 }
  if (boolFlag(childByName(node, 'strike'))) style.st = { s: 1 }
  const color = colorFromNode(childByName(node, 'color'))
  if (color) style.cl = { rgb: color }
  return Object.keys(style).length ? style : null
}

function parseFill(node) {
  if (!node) return null
  const pattern = childByName(node, 'patternFill')
  if (!pattern || attr(pattern, 'patternType') !== 'solid') return null
  return colorFromNode(childByName(pattern, 'fgColor')) || colorFromNode(childByName(pattern, 'bgColor'))
}

function parseBorderSide(node) {
  const name = attr(node, 'style')
  if (!name || !BORDER_IMPORT[name]) return null
  return { s: BORDER_IMPORT[name], cl: { rgb: colorFromNode(childByName(node, 'color')) || '#000000' } }
}

function parseBorder(node) {
  if (!node) return null
  const border = {}
  for (const side of ['top', 'right', 'bottom', 'left']) {
    const parsed = parseBorderSide(childByName(node, side))
    if (parsed) border[{ top: 't', right: 'r', bottom: 'b', left: 'l' }[side]] = parsed
  }
  return Object.keys(border).length ? border : null
}

function parseStyles(document) {
  if (!document) return { styles: {}, refs: [] }
  const customFormats = {}
  for (const item of byLocalName(childByName(document, 'numFmts'), 'numFmt')) {
    customFormats[Number(attr(item, 'numFmtId'))] = attr(item, 'formatCode')
  }
  const fonts = childrenByName(childByName(document, 'fonts'), 'font').map(parseFont)
  const fills = childrenByName(childByName(document, 'fills'), 'fill').map(parseFill)
  const borders = childrenByName(childByName(document, 'borders'), 'border').map(parseBorder)
  const xfs = childrenByName(childByName(document, 'cellXfs'), 'xf')
  const styles = {}
  const refs = []
  xfs.forEach((xf, index) => {
    const style = {}
    const font = fonts[Number(attr(xf, 'fontId', -1))]
    if (font) Object.assign(style, font)
    const background = fills[Number(attr(xf, 'fillId', -1))]
    if (background) style.bg = { rgb: background }
    const border = borders[Number(attr(xf, 'borderId', -1))]
    if (border) style.bd = border
    const numFmtId = Number(attr(xf, 'numFmtId', 0))
    const pattern = customFormats[numFmtId] || BUILTIN_NUM_FORMATS[numFmtId]
    if (pattern && pattern !== 'General') style.n = { pattern }
    const alignment = childByName(xf, 'alignment')
    if (alignment) {
      const horizontal = HORIZONTAL_IMPORT[String(attr(alignment, 'horizontal')).toLowerCase()]
      const vertical = VERTICAL_IMPORT[String(attr(alignment, 'vertical')).toLowerCase()]
      if (horizontal) style.ht = horizontal
      if (vertical) style.vt = vertical
      if (attr(alignment, 'wrapText') === '1' || attr(alignment, 'wrapText') === 'true') style.tb = 3
    }
    if (Object.keys(style).length) {
      const styleId = `s${index}`
      styles[styleId] = style
      refs[index] = styleId
    }
  })
  return { styles, refs }
}

function shiftFormula(formula, rowDelta, columnDelta) {
  if (!formula || (!rowDelta && !columnDelta)) return formula
  return formula.replace(/(?<![A-Z0-9_])(\$?)([A-Z]{1,3})(\$?)(\d+)(?![A-Z0-9_(])/g, (match, absCol, letters, absRow, digits) => {
    const col = columnIndex(letters)
    const row = Number(digits) - 1
    const nextCol = absCol ? col : Math.max(0, col + columnDelta)
    const nextRow = absRow ? row : Math.max(0, row + rowDelta)
    return `${absCol}${columnName(nextCol)}${absRow}${nextRow + 1}`
  })
}

function parseWorksheet(document, meta, styleInfo, sharedStrings) {
  const cellData = {}
  const rowData = {}
  const columnData = {}
  const autoFilter = parseAutoFilter(document)
  const litedocHiddenRows = parseLitedocHiddenRows(document)
  const filterRange = autoFilter?.ref || null
  const hasFilterCriteria = Boolean(autoFilter?.filterColumns?.length)
  let maxRow = 0
  let maxColumn = 0
  const sharedFormulas = new Map()
  const sheetData = childByName(document, 'sheetData')
  const rows = childrenByName(sheetData, 'row')
  let sequentialRow = 0
  for (const rowNode of rows) {
    const row = attr(rowNode, 'r') ? Number(attr(rowNode, 'r')) - 1 : sequentialRow
    sequentialRow = row + 1
    const height = attr(rowNode, 'ht')
    const rowInfo = {}
    if (height) rowInfo.h = pointsToPixels(height)
    const hidden = attr(rowNode, 'hidden') === '1' || attr(rowNode, 'hidden') === 'true'
    const hiddenByFilter = hasFilterCriteria
      && filterRange
      && row > filterRange.startRow
      && row <= filterRange.endRow
      && !litedocHiddenRows?.has(row)
    if (hidden && !hiddenByFilter) rowInfo.hd = 1
    if (Object.keys(rowInfo).length) rowData[row] = rowInfo
    let sequentialColumn = 0
    for (const cellNode of childrenByName(rowNode, 'c')) {
      const decoded = decodeCellRef(attr(cellNode, 'r'))
      const targetRow = decoded ? decoded.row : row
      const targetColumn = decoded ? decoded.column : sequentialColumn
      sequentialColumn = targetColumn + 1
      maxRow = Math.max(maxRow, targetRow)
      maxColumn = Math.max(maxColumn, targetColumn)
      const cell = {}
      const type = attr(cellNode, 't')
      const rawValue = attr(childByName(cellNode, 'v'), 'v')
      const valueNode = childByName(cellNode, 'v')
      const rawText = valueNode ? valueNode.textContent : rawValue
      if (type === 's') {
        if (rawText !== '') cell.v = sharedStrings[Number(rawText)] ?? ''
      } else if (type === 'inlineStr') {
        const inlineText = textFromNode(childByName(cellNode, 'is'))
        if (inlineText !== '') cell.v = inlineText
      } else if (type === 'str' || type === 'e' || type === 'd') {
        if (rawText !== '') cell.v = rawText
      } else if (type === 'b') {
        if (rawText !== '') cell.v = rawText === '1' || rawText === 'true'
      } else if (rawText !== '') {
        const numeric = Number(rawText)
        cell.v = Number.isFinite(numeric) ? numeric : rawText
      }
      const formulaNode = childByName(cellNode, 'f')
      if (formulaNode) {
        let formula = formulaNode.textContent || ''
        const formulaType = attr(formulaNode, 't')
        if (formulaType === 'shared') {
          const sharedIndex = attr(formulaNode, 'si')
          if (formula) {
            sharedFormulas.set(sharedIndex, { formula, row: targetRow, column: targetColumn })
          } else {
            const source = sharedFormulas.get(sharedIndex)
            if (source) {
              formula = shiftFormula(source.formula, targetRow - source.row, targetColumn - source.column)
            }
          }
        }
        if (formula) {
          cell.f = formula.startsWith('=') ? formula : `=${formula}`
          const ref = attr(formulaNode, 'ref')
          if (formulaType === 'array' && ref) cell.ref = ref
        }
      }
      const styleIndex = Number(attr(cellNode, 's', -1))
      if (styleIndex >= 0 && styleInfo.refs[styleIndex]) cell.s = styleInfo.refs[styleIndex]
      if (cell.v !== undefined || cell.f !== undefined) {
        if (!cellData[targetRow]) cellData[targetRow] = {}
        cellData[targetRow][targetColumn] = cell
      }
    }
  }

  const mergeData = []
  for (const merge of byLocalName(document, 'mergeCell')) {
    const range = decodeRange(attr(merge, 'ref'))
    if (range) {
      mergeData.push(range)
      maxRow = Math.max(maxRow, range.endRow)
      maxColumn = Math.max(maxColumn, range.endColumn)
    }
  }

  for (const colNode of childrenByName(childByName(document, 'cols'), 'col')) {
    const min = Math.max(0, Number(attr(colNode, 'min', 1)) - 1)
    const max = Math.max(min, Number(attr(colNode, 'max', 1)) - 1)
    maxColumn = Math.max(maxColumn, max)
    const width = attr(colNode, 'width')
    const hidden = attr(colNode, 'hidden') === '1' || attr(colNode, 'hidden') === 'true'
    if (!width && !hidden) continue
    for (let column = min; column <= Math.min(max, min + 512); column++) {
      const info = {}
      if (width) info.w = excelWidthToPixels(width)
      if (hidden) info.hd = 1
      columnData[column] = info
    }
  }

  const pane = byLocalName(document, 'pane')[0]
  const freeze = {
    xSplit: Number(attr(pane, 'xSplit', 0)) || 0,
    ySplit: Number(attr(pane, 'ySplit', 0)) || 0,
    startRow: Number(attr(pane, 'ySplit', 0)) || 0,
    startColumn: Number(attr(pane, 'xSplit', 0)) || 0,
  }
  const format = byLocalName(document, 'sheetFormatPr')[0]
  const defaultRowHeight = pointsToPixels(attr(format, 'defaultRowHeight', DEFAULT_ROW_HEIGHT * 0.75))
  const defaultColumnWidth = attr(format, 'defaultColWidth')
    ? excelWidthToPixels(attr(format, 'defaultColWidth'))
    : DEFAULT_COLUMN_WIDTH
  if (filterRange) {
    maxRow = Math.max(maxRow, filterRange.endRow)
    maxColumn = Math.max(maxColumn, filterRange.endColumn)
  }

  return {
    autoFilter,
    worksheet: {
      id: `sheet-${meta.sheetId}`,
      name: meta.name,
      tabColor: meta.tabColor || '',
      hidden: meta.hidden ? 1 : 0,
      freeze,
      rowCount: Math.max(200, maxRow + 50),
      columnCount: Math.max(26, maxColumn + 10),
      zoomRatio: 1,
      scrollTop: 0,
      scrollLeft: 0,
      defaultColumnWidth,
      defaultRowHeight,
      mergeData,
      cellData,
      rowData,
      columnData,
      rowHeader: { width: 46 },
      columnHeader: { height: 20 },
      showGridlines: 1,
      rightToLeft: 0,
    },
  }
}

function relationshipId(node) {
  return Array.from(node.attributes || []).find(
    (item) => item.localName === 'id' && item.namespaceURI === REL_NS,
  )?.value || attr(node, 'r:id')
}

export async function xlsxToWorkbook(input, fileName = 'workbook.xlsx') {
  let archive
  try {
    archive = unzipSync(new Uint8Array(input))
  } catch (_) {
    throw new Error('无法解析 XLSX 文件，请确认文件是有效的 .xlsx')
  }
  const workbookXml = parseXml(archive, 'xl/workbook.xml')
  if (!workbookXml) throw new Error('XLSX 缺少 workbook.xml')
  const relsXml = parseXml(archive, 'xl/_rels/workbook.xml.rels')
  const relationships = {}
  for (const rel of byLocalName(relsXml, 'Relationship')) {
    relationships[attr(rel, 'Id')] = resolveZipPath('xl', attr(rel, 'Target'))
  }
  const sharedStrings = parseSharedStrings(parseXml(archive, 'xl/sharedStrings.xml'))
  const styleInfo = parseStyles(parseXml(archive, 'xl/styles.xml'))
  const sheets = {}
  const sheetOrder = []
  const filterResources = {}
  for (const sheetNode of byLocalName(workbookXml, 'sheet')) {
    const target = relationships[relationshipId(sheetNode)]
    if (!target || !archive[target]) continue
    const sheetId = attr(sheetNode, 'sheetId', String(sheetOrder.length + 1))
    const name = attr(sheetNode, 'name', `Sheet${sheetOrder.length + 1}`)
    const hiddenState = attr(sheetNode, 'state')
    const sheetDocument = parseXml(archive, target)
    const tabColor = colorFromNode(byLocalName(sheetDocument, 'tabColor')[0]) || ''
    const parsed = parseWorksheet(sheetDocument, {
      sheetId,
      name,
      hidden: hiddenState === 'hidden' || hiddenState === 'veryHidden',
      tabColor,
    }, styleInfo, sharedStrings)
    const worksheet = parsed.worksheet
    sheets[worksheet.id] = worksheet
    sheetOrder.push(worksheet.id)
    if (parsed.autoFilter) filterResources[worksheet.id] = parsed.autoFilter
  }
  if (!sheetOrder.length) throw new Error('XLSX 中没有可读取的工作表')
  const workbookProperties = byLocalName(workbookXml, 'workbookPr')[0]
  const workbookData = {
    id: `litedoc-${Date.now().toString(36)}`,
    name: String(fileName || 'workbook.xlsx').replace(/\.xlsx$/i, ''),
    appVersion: UNIVER_APP_VERSION,
    locale: 'zh-CN',
    dateSystem: attr(workbookProperties, 'date1904') === '1' ? 'date1904' : 'date1900',
    styles: styleInfo.styles,
    sheetOrder,
    sheets,
  }
  if (Object.keys(filterResources).length) {
    workbookData.resources = [{
      name: 'SHEET_FILTER_PLUGIN',
      data: JSON.stringify(filterResources),
    }]
  }
  return workbookData
}

function resolveStyle(styleRef, styles) {
  if (!styleRef) return null
  return typeof styleRef === 'string' ? styles?.[styleRef] || null : styleRef
}

function documentText(data) {
  const stream = data?.body?.data?.stream
  if (!Array.isArray(stream)) return ''
  return stream.map((item) => {
    if (typeof item === 'string') return item
    return item?.text || item?.insert || ''
  }).join('')
}

function cellText(cell) {
  if (cell?.v !== null && cell?.v !== undefined) return cell.v
  return documentText(cell?.p)
}

class StyleRegistry {
  constructor() {
    this.fonts = [{ size: 11, name: 'Calibri' }]
    this.fontMap = new Map([['default', 0]])
    this.fills = [null, 'gray125']
    this.fillMap = new Map()
    this.borders = [{}]
    this.borderMap = new Map([['default', 0]])
    this.numFmts = []
    this.numFmtMap = new Map([['General', 0]])
    this.xfs = [{ numFmtId: 0, fontId: 0, fillId: 0, borderId: 0, alignment: null }]
    this.xfMap = new Map([['default', 0]])
  }

  internFont(style) {
    const font = {}
    if (style.ff) font.name = style.ff
    if (style.fs) font.size = Number(style.fs)
    if (style.bl === 1) font.bold = true
    if (style.it === 1) font.italic = true
    if (style.ul?.s === 1) font.underline = true
    if (style.st?.s === 1) font.strike = true
    if (style.cl?.rgb) font.color = argbFromColor(style.cl.rgb)
    if (!Object.keys(font).length) return 0
    const key = JSON.stringify(font)
    if (this.fontMap.has(key)) return this.fontMap.get(key)
    const index = this.fonts.length
    this.fonts.push(font)
    this.fontMap.set(key, index)
    return index
  }

  internFill(style) {
    const argb = argbFromColor(style.bg?.rgb)
    if (!argb) return 0
    if (this.fillMap.has(argb)) return this.fillMap.get(argb)
    const index = this.fills.length
    this.fills.push(argb)
    this.fillMap.set(argb, index)
    return index
  }

  internBorder(style) {
    const border = {}
    for (const [key, target] of [['t', 'top'], ['r', 'right'], ['b', 'bottom'], ['l', 'left']]) {
      const side = style.bd?.[key]
      if (!side?.s) continue
      border[target] = {
        style: BORDER_EXPORT[side.s] || 'thin',
        color: argbFromColor(side.cl?.rgb) || 'FF000000',
      }
    }
    if (!Object.keys(border).length) return 0
    const key = JSON.stringify(border)
    if (this.borderMap.has(key)) return this.borderMap.get(key)
    const index = this.borders.length
    this.borders.push(border)
    this.borderMap.set(key, index)
    return index
  }

  internNumFmt(pattern) {
    if (!pattern || pattern === 'General') return 0
    if (this.numFmtMap.has(pattern)) return this.numFmtMap.get(pattern)
    const id = 164 + this.numFmts.length
    this.numFmts.push({ id, pattern })
    this.numFmtMap.set(pattern, id)
    return id
  }

  getIndex(style) {
    if (!style || !Object.keys(style).length) return 0
    const key = JSON.stringify(style)
    if (this.xfMap.has(key)) return this.xfMap.get(key)
    const xf = {
      numFmtId: this.internNumFmt(style.n?.pattern),
      fontId: this.internFont(style),
      fillId: this.internFill(style),
      borderId: this.internBorder(style),
      alignment: null,
    }
    const horizontal = HORIZONTAL_EXPORT[style.ht]
    const vertical = VERTICAL_EXPORT[style.vt]
    const wrap = style.tb === 3
    if (horizontal || vertical || wrap) xf.alignment = { horizontal, vertical, wrap }
    const index = this.xfs.length
    this.xfs.push(xf)
    this.xfMap.set(key, index)
    return index
  }

  toXml() {
    const fontXml = this.fonts.map((font) => {
      const parts = []
      if (font.bold) parts.push('<b/>')
      if (font.italic) parts.push('<i/>')
      if (font.strike) parts.push('<strike/>')
      if (font.underline) parts.push('<u/>')
      if (font.color) parts.push(`<color rgb="${font.color}"/>`)
      parts.push(`<sz val="${font.size ?? 11}"/>`)
      parts.push(`<name val="${xmlEscape(font.name || 'Calibri')}"/>`)
      return `<font>${parts.join('')}</font>`
    }).join('')
    const fillXml = this.fills.map((fill) => {
      if (!fill) return '<fill><patternFill patternType="none"/></fill>'
      if (fill === 'gray125') return '<fill><patternFill patternType="gray125"/></fill>'
      return `<fill><patternFill patternType="solid"><fgColor rgb="${fill}"/><bgColor indexed="64"/></patternFill></fill>`
    }).join('')
    const borderXml = this.borders.map((border) => {
      const sides = ['left', 'right', 'top', 'bottom'].map((side) => {
        const data = border[side]
        if (!data) return `<${side}/>`
        return `<${side} style="${data.style}"><color rgb="${data.color}"/></${side}>`
      }).join('')
      return `<border>${sides}<diagonal/></border>`
    }).join('')
    const numFmtXml = this.numFmts.length
      ? `<numFmts count="${this.numFmts.length}">${this.numFmts.map((item) => `<numFmt numFmtId="${item.id}" formatCode="${xmlEscape(item.pattern)}"/>`).join('')}</numFmts>`
      : ''
    const xfXml = this.xfs.map((xf) => {
      let content = ''
      let attrs = `numFmtId="${xf.numFmtId}" fontId="${xf.fontId}" fillId="${xf.fillId}" borderId="${xf.borderId}" xfId="0"`
      if (xf.fontId) attrs += ' applyFont="1"'
      if (xf.fillId) attrs += ' applyFill="1"'
      if (xf.borderId) attrs += ' applyBorder="1"'
      if (xf.numFmtId) attrs += ' applyNumberFormat="1"'
      if (xf.alignment) {
        attrs += ' applyAlignment="1"'
        let alignment = ''
        if (xf.alignment.horizontal) alignment += ` horizontal="${xf.alignment.horizontal}"`
        if (xf.alignment.vertical) alignment += ` vertical="${xf.alignment.vertical}"`
        if (xf.alignment.wrap) alignment += ' wrapText="1"'
        if (alignment) content = `<alignment${alignment}/>`
      }
      return content ? `<xf ${attrs}>${content}</xf>` : `<xf ${attrs}/>`
    }).join('')
    return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
${numFmtXml}
<fonts count="${this.fonts.length}">${fontXml}</fonts>
<fills count="${this.fills.length}">${fillXml}</fills>
<borders count="${this.borders.length}">${borderXml}</borders>
<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
<cellXfs count="${this.xfs.length}">${xfXml}</cellXfs>
<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
<dxfs count="0"/>
<tableStyles count="0" defaultTableStyle="TableStyleMedium2" defaultPivotStyle="PivotStyleLight16"/>
</styleSheet>`
  }
}

function buildSharedStrings() {
  const values = []
  const indexes = new Map()
  return {
    values,
    index(value) {
      const text = String(value ?? '')
      if (indexes.has(text)) return indexes.get(text)
      const index = values.length
      values.push(text)
      indexes.set(text, index)
      return index
    },
    toXml(count) {
      return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="${count}" uniqueCount="${values.length}">
${values.map((value) => `<si><t xml:space="preserve">${xmlEscape(value)}</t></si>`).join('')}
</sst>`
    },
  }
}

function buildCellXml(cell, styleIndex, sharedStrings) {
  const value = cellText(cell)
  const formula = cell?.f ? String(cell.f).replace(/^=/, '') : ''
  const attrs = []
  if (styleIndex) attrs.push(`s="${styleIndex}"`)
  if (formula) {
    if (typeof value === 'boolean') attrs.push('t="b"')
    else if (typeof value === 'string' && value !== '') attrs.push('t="str"')
  } else if (typeof value === 'string' && value !== '') {
    attrs.push('t="s"')
  } else if (typeof value === 'boolean') {
    attrs.push('t="b"')
  }
  const body = []
  if (formula) body.push(`<f>${xmlEscape(formula)}</f>`)
  if (value !== null && value !== undefined && value !== '') {
    if (formula && typeof value === 'string') body.push(`<v>${xmlEscape(value)}</v>`)
    else if (typeof value === 'boolean') body.push(`<v>${value ? 1 : 0}</v>`)
    else if (!formula && typeof value === 'string') body.push(`<v>${sharedStrings.index(value)}</v>`)
    else if (Number.isFinite(Number(value))) body.push(`<v>${Number(value)}</v>`)
    else body.push(`<v>${xmlEscape(value)}</v>`)
  }
  return `<c${attrs.length ? ` ${attrs.join(' ')}` : ''}>${body.join('')}</c>`
}

function filterResourcesFromSnapshot(resources) {
  const resource = (Array.isArray(resources) ? resources : []).find(
    (item) => item?.name === 'SHEET_FILTER_PLUGIN',
  )
  if (!resource?.data) return {}
  try {
    if (typeof resource.data === 'string') return JSON.parse(resource.data) || {}
    return resource.data || {}
  } catch (_) {
    return {}
  }
}

function buildAutoFilterXml(autoFilter) {
  const range = autoFilter?.ref
  if (!range || !Number.isFinite(Number(range.startRow)) || !Number.isFinite(Number(range.startColumn))) {
    return { xml: '', filteredRows: new Set() }
  }
  const normalized = {
    startRow: Math.max(0, Number(range.startRow)),
    endRow: Math.max(0, Number(range.endRow)),
    startColumn: Math.max(0, Number(range.startColumn)),
    endColumn: Math.max(0, Number(range.endColumn)),
  }
  const columns = []
  for (const item of autoFilter.filterColumns || []) {
    const absoluteColumn = Number(item?.colId)
    const relativeColumn = absoluteColumn - normalized.startColumn
    if (!Number.isInteger(relativeColumn) || relativeColumn < 0 || absoluteColumn > normalized.endColumn) {
      continue
    }
    const parts = []
    if (item.filters) {
      const values = Array.isArray(item.filters.filters) ? item.filters.filters : []
      const blank = item.filters.blank === true
      if (values.length || blank) {
        const attrs = blank ? ' blank="1"' : ''
        const filters = values.map((value) => `<filter val="${xmlEscape(value)}"/>`).join('')
        parts.push(`<filters${attrs}>${filters}</filters>`)
      }
    } else if (item.customFilters?.customFilters?.length) {
      const and = item.customFilters.and ? ' and="1"' : ''
      const customFilters = item.customFilters.customFilters
        .slice(0, 2)
        .map((filter) => {
          const operator = filter.operator && filter.operator !== 'equal'
            ? ` operator="${xmlEscape(filter.operator)}"`
            : ''
          return `<customFilter${operator} val="${xmlEscape(filter.val)}"/>`
        })
        .join('')
      parts.push(`<customFilters${and}>${customFilters}</customFilters>`)
    }
    if (parts.length) {
      columns.push(`<filterColumn colId="${relativeColumn}">${parts.join('')}</filterColumn>`)
    }
  }
  const xml = columns.length
    ? `<autoFilter ref="${encodeRange(normalized)}">${columns.join('')}</autoFilter>`
    : `<autoFilter ref="${encodeRange(normalized)}"/>`
  return {
    xml,
    filteredRows: new Set((autoFilter.cachedFilteredOut || []).map(Number).filter(Number.isFinite)),
  }
}

function buildSheetXml(sheet, snapshotStyles, registry, sharedStrings, autoFilter) {
  const cellData = sheet.cellData || {}
  const rowData = sheet.rowData || {}
  const columnData = sheet.columnData || {}
  const filterXml = buildAutoFilterXml(autoFilter)
  const rowKeys = new Set([
    ...Object.keys(cellData).filter((key) => Object.keys(cellData[key] || {}).length),
    ...Object.keys(rowData),
  ])
  const rows = Array.from(rowKeys).map(Number).filter(Number.isFinite).sort((a, b) => a - b)
  let maxColumn = -1
  let stringCount = 0
  const rowXml = rows.map((row) => {
    const columns = Object.keys(cellData[row] || {}).map(Number).filter(Number.isFinite).sort((a, b) => a - b)
    const rowProps = rowData[row] || {}
    const attrs = [`r="${row + 1}"`]
    if (rowProps.h) {
      attrs.push(`ht="${pixelsToPoints(rowProps.h).toFixed(2)}"`)
      attrs.push('customHeight="1"')
    }
    if (rowProps.hd === 1 || filterXml.filteredRows.has(row)) attrs.push('hidden="1"')
    const cells = columns.map((column) => {
      maxColumn = Math.max(maxColumn, column)
      const cell = cellData[row][column]
      if (typeof cellText(cell) === 'string' && cellText(cell) !== '') stringCount++
      const styleIndex = registry.getIndex(resolveStyle(cell?.s, snapshotStyles))
      return buildCellXml(cell, styleIndex, sharedStrings).replace('<c', `<c r="${columnName(column)}${row + 1}"`, 1)
    }).join('')
    return `<row ${attrs.join(' ')}>${cells}</row>`
  }).join('')

  const columnXml = Object.keys(columnData).map(Number).filter(Number.isFinite).sort((a, b) => a - b).map((column) => {
    const data = columnData[column] || {}
    const attrs = [`min="${column + 1}"`, `max="${column + 1}"`]
    if (data.w) {
      attrs.push(`width="${pixelsToExcelWidth(data.w)}"`)
      attrs.push('customWidth="1"')
    }
    if (data.hd === 1) attrs.push('hidden="1"')
    return `<col ${attrs.join(' ')}/>`
  }).join('')
  const mergeData = (sheet.mergeData || []).filter(Boolean).map(encodeRange)
  const merges = mergeData.length
    ? `<mergeCells count="${mergeData.length}">${mergeData.map((ref) => `<mergeCell ref="${ref}"/>`).join('')}</mergeCells>`
    : ''
  const freeze = sheet.freeze || {}
  const xSplit = Number(freeze.xSplit || 0)
  const ySplit = Number(freeze.ySplit || 0)
  let pane = ''
  if (xSplit || ySplit) {
    const activePane = xSplit && ySplit ? 'bottomRight' : (xSplit ? 'topRight' : 'bottomLeft')
    pane = `<pane xSplit="${xSplit}" ySplit="${ySplit}" topLeftCell="${columnName(xSplit)}${ySplit + 1}" activePane="${activePane}" state="frozen"/>`
  }
  const showGridLines = sheet.showGridlines === 0 ? '0' : '1'
  const manuallyHiddenRows = rows.filter((row) => rowData[row]?.hd === 1)
  const litedocState = manuallyHiddenRows.length
    ? `<extLst><ext uri="${LITEDOC_STATE_EXT_URI}"><ld:spreadsheetState xmlns:ld="${LITEDOC_STATE_NS}">${manuallyHiddenRows.map((row) => `<ld:hiddenRow index="${row}"/>`).join('')}</ld:spreadsheetState></ext></extLst>`
    : ''
  const lastColumn = columnName(Math.max(0, maxColumn))
  const lastRow = Math.max(1, rows.length ? rows[rows.length - 1] + 1 : 1)
  const cols = columnXml ? `<cols>${columnXml}</cols>` : ''
  return {
    xml: `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="${REL_NS}">
<dimension ref="A1:${lastColumn}${lastRow}"/>
<sheetViews><sheetView showGridLines="${showGridLines}" workbookViewId="0">${pane}</sheetView></sheetViews>
<sheetFormatPr defaultRowHeight="${pixelsToPoints(sheet.defaultRowHeight || DEFAULT_ROW_HEIGHT).toFixed(2)}"/>
${cols}
<sheetData>${rowXml}</sheetData>
${filterXml.xml}
${merges}
<pageMargins left="0.7" right="0.7" top="0.75" bottom="0.75" header="0.3" footer="0.3"/>
${litedocState}
</worksheet>`,
    stringCount,
  }
}

export function workbookToXlsx(snapshot, fileName = 'workbook.xlsx') {
  const workbook = snapshot || {}
  const sheets = workbook.sheets || {}
  const sheetOrder = (workbook.sheetOrder || Object.keys(sheets)).filter((id) => sheets[id])
  if (!sheetOrder.length) {
    const fallbackId = 'sheet-1'
    workbook.sheets = { [fallbackId]: { id: fallbackId, name: 'Sheet1', cellData: {}, mergeData: [] } }
    workbook.sheetOrder = [fallbackId]
    sheetOrder.push(fallbackId)
  }
  const registry = new StyleRegistry()
  const sharedStrings = buildSharedStrings()
  const filterResources = filterResourcesFromSnapshot(workbook.resources)
  const sheetFiles = []
  let totalStrings = 0
  sheetOrder.forEach((id, index) => {
    const built = buildSheetXml(
      workbook.sheets[id],
      workbook.styles || {},
      registry,
      sharedStrings,
      filterResources[id],
    )
    totalStrings += built.stringCount
    sheetFiles.push({ id, index, xml: built.xml, sheet: workbook.sheets[id] })
  })
  const sheetOverrides = sheetFiles.map((_, index) => `<Override PartName="/xl/worksheets/sheet${index + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>`).join('')
  const contentTypes = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
${sheetOverrides}
<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
<Override PartName="/xl/sharedStrings.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"/>
<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>
<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>
</Types>`
  const rootRels = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>
<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>
</Relationships>`
  const now = new Date().toISOString()
  const core = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
<dc:creator>LiteDoc</dc:creator><cp:lastModifiedBy>LiteDoc</cp:lastModifiedBy>
<dcterms:created xsi:type="dcterms:W3CDTF">${now}</dcterms:created>
<dcterms:modified xsi:type="dcterms:W3CDTF">${now}</dcterms:modified>
</cp:coreProperties>`
  const app = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">
<Application>LiteDoc</Application><DocSecurity>0</DocSecurity><ScaleCrop>false</ScaleCrop>
<HeadingPairs><vt:vector size="2" baseType="variant"><vt:variant><vt:lpstr>Worksheets</vt:lpstr></vt:variant><vt:variant><vt:i4>${sheetFiles.length}</vt:i4></vt:variant></vt:vector></HeadingPairs>
<TitlesOfParts><vt:vector size="${sheetFiles.length}" baseType="lpstr">${sheetFiles.map((item) => `<vt:lpstr>${xmlEscape(item.sheet.name || `Sheet${item.index + 1}`)}</vt:lpstr>`).join('')}</vt:vector></TitlesOfParts>
</Properties>`
  const workbookSheets = sheetFiles.map((item, index) => {
    const hidden = item.sheet.hidden === 1 ? ' state="hidden"' : ''
    return `<sheet name="${xmlEscape(item.sheet.name || `Sheet${index + 1}`)}" sheetId="${index + 1}" r:id="rId${index + 1}"${hidden}/>`
  }).join('')
  const workbookXml = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="${REL_NS}">
<bookViews><workbookView xWindow="0" yWindow="0" windowWidth="16000" windowHeight="9000" activeTab="0"/></bookViews>
<sheets>${workbookSheets}</sheets>
<calcPr calcId="191029" fullCalcOnLoad="1"/>
</workbook>`
  const workbookRels = `<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
${sheetFiles.map((_, index) => `<Relationship Id="rId${index + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${index + 1}.xml"/>`).join('')}
<Relationship Id="rId${sheetFiles.length + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
<Relationship Id="rId${sheetFiles.length + 2}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings" Target="sharedStrings.xml"/>
</Relationships>`
  const files = {
    '[Content_Types].xml': strToU8(contentTypes),
    '_rels/.rels': strToU8(rootRels),
    'docProps/core.xml': strToU8(core),
    'docProps/app.xml': strToU8(app),
    'xl/workbook.xml': strToU8(workbookXml),
    'xl/_rels/workbook.xml.rels': strToU8(workbookRels),
    'xl/styles.xml': strToU8(registry.toXml()),
    'xl/sharedStrings.xml': strToU8(sharedStrings.toXml(totalStrings)),
  }
  sheetFiles.forEach((item, index) => {
    files[`xl/worksheets/sheet${index + 1}.xml`] = strToU8(item.xml)
  })
  const bytes = zipSync(files, { level: 6 })
  return new Blob([bytes], {
    type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  })
}
