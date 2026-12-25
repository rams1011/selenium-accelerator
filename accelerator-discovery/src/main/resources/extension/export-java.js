// Writes the list as a page object that needs only Selenium: one locator per element and a method for what a person
// does with it. A row's element takes the row's value; an element in a frame switches to the frame and back.

const ACC_JAVA_WORDS = new Set(('abstract assert boolean break byte case catch char class const continue default do double else enum '
  + 'extends final finally float for goto if implements import instanceof int interface long native new package private protected '
  + 'public return short static strictfp super switch synchronized this throw throws transient try void volatile while true false '
  + 'null var record yield sealed permits driver wait find shadow value inFrame').split(' '));

function accIdentifier(name, taken, upper) {
  const words = name.normalize('NFKD').replace(/[\u0300-\u036f]/g, '').split(/[^\p{L}\p{N}]+/u).filter(Boolean);
  let id = words.map((w, i) => (i || upper ? w[0].toUpperCase() : w[0].toLowerCase()) + w.slice(1)).join('') || (upper ? 'Element' : 'element');
  if (/^\p{N}/u.test(id)) id = (upper ? 'N' : 'n') + id;
  if (!upper && ACC_JAVA_WORDS.has(id)) id += 'Element';
  let out = id;
  for (let i = 2; taken.has(out.toLowerCase()); i++) out = id + '_' + i;
  taken.add(out.toLowerCase());
  return out;
}

const accJavaString = s => '"' + s.replace(/\\/g, '\\\\').replace(/"/g, '\\"').replace(/\n/g, '\\n').replace(/\r/g, '\\r').replace(/\t/g, '\\t') + '"';

function accJava(page, settings) {
  const taken = new Set();
  const className = accIdentifier(page.name, new Set(), true).replace(/Page$/, '') + 'Page';
  const fields = [];
  const methods = [];
  const frames = new Map();
  let shadow = false, select = false, rows = false;

  for (const e of page.elements) {
    const id = accIdentifier(e.name, taken, false);
    const Id = id[0].toUpperCase() + id.slice(1);
    const names = new Set(['value', 'on', 'path']);
    const args = Object.keys(e.params).map(k => [k, accIdentifier(k, names, false)]);
    // the text of a locator as a Java expression, its ${...} as the method's arguments
    const text = s => s.split(/(\$\{[^}]+\})/).filter(Boolean).map(p => {
      const a = args.find(x => p === '${' + x[0] + '}');
      return a ? a[1] : accJavaString(p);
    }).join(' + ') || '""';
    const c = accCompile(e.locators[0]);
    const m = /^(id|name)=(.*)$/s.exec(e.locators[0].trim());
    const given = args.map(a => 'String ' + a[1]).join(', ');
    let by;
    if (c.by === 'shadow') {
      shadow = true;
      by = 'shadow(' + c.path.map(text).join(', ') + ')';
    } else {
      const made = 'By.' + (m ? m[1] : c.by === 'css' ? 'cssSelector' : 'xpath') + '(' + text(m ? m[2].trim() : c.value) + ')';
      const weak = e.quality === 'weak' ? '   // REVIEW: position-based' : '';
      if (args.length) {
        fields.push('    private static By ' + id + '(' + given + ') {' + weak, '        return ' + made + ';', '    }');
        by = 'find(' + id + '(' + args.map(a => a[1]).join(', ') + '))';
      } else {
        fields.push('    private static final By ' + id + ' = ' + made + ';' + weak);
        by = 'find(' + id + ')';
      }
    }
    if (e.frame && !frames.has(e.frame)) {
      const f = accCompile(page.frames[e.frame]);
      const fid = accIdentifier(e.frame + ' frame', taken, false);
      frames.set(e.frame, fid);
      fields.push('    private static final By ' + fid + ' = By.' + (f.by === 'css' ? 'cssSelector' : 'xpath') + '(' + accJavaString(f.value) + ');');
    }
    const method = (type, name, extra, body) => {
      const params = [given, extra].filter(Boolean).join(', ');
      const inFrame = e.frame ? ['        inFrame(' + frames.get(e.frame) + ');', '        try {', ...body.map(l => '    ' + l),
        '        } finally {', '            driver.switchTo().defaultContent();', '        }'] : body;
      methods.push('', '    public ' + type + ' ' + name + '(' + params + ') {', ...inFrame, '    }');
    };
    const p = '        ';
    switch (e.kind) {
      case 'field':
        method('void', 'enter' + Id, 'String value', [p + 'WebElement field = ' + by + ';', p + 'field.clear();', p + 'field.sendKeys(value);']);
        break;
      case 'dropdown':
        if (e.tag === 'select') {
          select = true;
          method('void', 'select' + Id, 'String value', [p + 'new Select(' + by + ').selectByVisibleText(value);']);
        } else method('void', 'open' + Id, '', [p + by + '.click();']);
        break;
      case 'checkbox':
        method('void', 'set' + Id, 'boolean on', [p + 'WebElement box = ' + by + ';', p + 'if (box.isSelected() != on) {', p + '    box.click();', p + '}']);
        break;
      case 'file input':
        method('void', 'upload' + Id, 'String value', [p + by + '.sendKeys(value);']);
        break;
      case 'table':
        rows = true;
        method('List<String>', id + 'Rows', '', [p + 'return ' + by + '.findElements(By.cssSelector("tr, [role=row]")).stream().map(WebElement::getText).toList();']);
        break;
      case 'heading': case 'message': case 'cell':
        method('String', id + 'Text', '', [p + 'return ' + by + '.getText();']);
        break;
      default:
        method('void', 'click' + Id, '', [p + by + '.click();']);
    }
  }

  const imports = ['org.openqa.selenium.By', 'org.openqa.selenium.WebDriver', 'org.openqa.selenium.WebElement',
    'org.openqa.selenium.support.ui.ExpectedConditions', 'org.openqa.selenium.support.ui.WebDriverWait'];
  if (shadow) imports.push('org.openqa.selenium.SearchContext');
  if (select) imports.push('org.openqa.selenium.support.ui.Select');
  const out = [...imports.sort().map(i => 'import ' + i + ';'), '', 'import java.time.Duration;'];
  if (rows) out.push('import java.util.List;');
  out.push('', '/** ' + page.name.replace(/[*@{}\\]/g, ' ') + ': ' + accPagePattern(page.url, settings).replace(/[*\\]/g, ' ') + ' */',
    'public class ' + className + ' {', '', ...fields, '', '    private final WebDriver driver;', '    private final WebDriverWait wait;', '',
    '    public ' + className + '(WebDriver driver) {', '        this.driver = driver;',
    '        this.wait = new WebDriverWait(driver, Duration.ofSeconds(10));', '    }', ...methods, '',
    // present is enough: a file input or a styled checkbox is often hidden
    '    private WebElement find(By by) {', '        return wait.until(ExpectedConditions.presenceOfElementLocated(by));', '    }');
  if (shadow) {
    out.push('', '    /** The element at the end of the path; each part before it is a web component. */',
      '    private WebElement shadow(String... path) {', '        return wait.until(d -> {', '            SearchContext in = d;',
      '            for (int i = 0; i < path.length - 1; i++) {', '                in = in.findElement(By.cssSelector(path[i])).getShadowRoot();',
      '            }', '            return in.findElement(By.cssSelector(path[path.length - 1]));', '        });', '    }');
  }
  if (frames.size) {
    out.push('', '    private void inFrame(By frame) {', '        driver.switchTo().defaultContent();',
      '        wait.until(ExpectedConditions.frameToBeAvailableAndSwitchToIt(frame));', '    }');
  }
  return { className, text: out.join('\n') + '\n}\n' };
}
