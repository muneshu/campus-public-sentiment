const fs = require('fs');
const path = require('path');

const htmlPath = path.join(__dirname, '..', 'campus-sentiment-twin-prd.html');
const html = fs.readFileSync(htmlPath, 'utf8');
const re = /<svg[\s\S]*?<\/svg>/g;
const found = html.match(re) || [];
let saved = 0;
found.forEach((svg) => {
  const label = (svg.match(/aria-label="([^"]*)"/) || [])[1] || '';
  if (label.includes('系统架构')) {
    const normalized = svg.replace('<svg ', '<svg xmlns="http://www.w3.org/2000/svg" ');
    fs.writeFileSync(path.join(__dirname, 'architecture.svg'), normalized);
    saved += 1;
    console.log('saved architecture.svg ->', label);
  }
});
console.log('total inline svg:', found.length, 'saved:', saved);
