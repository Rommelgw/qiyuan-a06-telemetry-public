/* Shared display for bounded, metadata-only startup reports. */
(function(root){'use strict';
const names={'org.qiyuan.community.telemetry':'A06 Телеметрия'};
const statuses={checked:'Проверено',error:'Проверка не удалась',timeout:'Проверка не завершилась за 5 секунд'};
const kinds={crash:'Приложение аварийно завершилось',native_crash:'Сбой нативного компонента приложения',anr:'Приложение не отвечало',initialization_failure:'Не удалось инициализировать приложение'};
const esc=v=>String(v??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const when=t=>{const d=new Date(t);return Number.isNaN(d.getTime())?'Время неизвестно':d.toLocaleString('ru-RU');};
function render(d){
 if(!d)return '<div class="panel"><h2>Проверка запуска ещё не получена</h2><p>Отчёт собирается один раз вместе с первым обычным снимком после начального снимка энергии. Проверяются только сбои самого приложения.</p></div>';
 const sources=(Array.isArray(d.sources)?d.sources:[]).filter(s=>Object.prototype.hasOwnProperty.call(statuses,s.status)),events=Array.isArray(d.events)?d.events:[],available=sources.filter(s=>s.status==='checked').length;
 const summary=events.length?'Обнаружено событий: '+events.length:available?'В доступной истории сбоев не найдено':'Проверка приложения недоступна';
 return '<div class="panel startupSummary"><h2>'+esc(summary)+'</h2>'+(d.telemetry_read_status==='failed'?'<p class="note">Первый снимок автомобиля получить не удалось. Отправлен только отчёт диагностики.</p>':'')+'<p>Период проверки · '+esc(when(d.window_start))+' — '+esc(when(d.checked_at))+'</p>'+(d.truncated&&available?'<details class="note"><summary>О полноте проверки</summary><p>Приложение проверяет до 16 последних завершений процессов на приложение и учитывает только события за период запуска. В проверку могла не попасть часть записей Android. Снимки автомобиля и поездки сохраняются отдельно. Ничего очищать не нужно.</p></details>':'')+'</div><div class="startupSources">'+sources.map(s=>'<article class="panel"><h3>'+esc(names[s.package_name]||s.package_name)+'</h3><p>'+esc(statuses[s.status]||'Неизвестный результат проверки')+'</p></article>').join('')+'</div><div class="startupEvents">'+events.map(e=>'<details class="panel"><summary>'+esc(names[e.package_name]||e.package_name)+' · '+esc(kinds[e.kind]||'Неизвестное событие')+'</summary><p>'+esc(when(e.time))+'</p><p>Android сохранил запись о завершении процесса. Для причины может потребоваться отдельная проверка по ADB.</p><p>Процесс: '+esc(e.process_name)+'</p></details>').join('')+'</div><p class="note">Проверка охватывает только запуск. Обычное закрытие приложения при выключении автомобиля не считается сбоем.</p>';
}
root.StartupGuide={render};
})(typeof globalThis!=='undefined'?globalThis:this);
